#!/usr/bin/env python3
"""Run the one-off Quickwit metastore bootstrap ECS task and wait for it.

The task (family <prefix>-quickwit-bootstrap, defined in
terraform/modules/quickwit) creates the `quickwit` role and the
`quickwit_metastore` database on the existing RDS instance if missing and
re-syncs the role password with Secrets Manager. It is idempotent: running
this script again is safe.

No AWS CLI needed; boto3 only. Subnets/security group are discovered by
tag/name so the script does not depend on Terraform outputs:

  subnets: tag Name = <prefix>-private-app-*
  SG:      group-name = <prefix>-ecs-sg   (backend ECS SG, DB SG allows it)

Credentials come from the standard boto3 chain (env vars / ~/.aws).
Exit code = bootstrap container exit code (1 on any orchestration error).
"""

import argparse
import sys
import time

try:
    import boto3
    from botocore.exceptions import BotoCoreError, ClientError
except ImportError:
    sys.exit("boto3 not installed: pip install boto3 (or run the task manually, see DEPLOY-DEV.md Quickwit section)")


def parse_args():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--name-prefix", default="orchestrate-dev",
                   help="resource name prefix (default: orchestrate-dev)")
    p.add_argument("--region", default="ap-southeast-1")
    p.add_argument("--cluster", default=None,
                   help="ECS cluster (default: <prefix>-cluster)")
    p.add_argument("--task-definition", default=None,
                   help="bootstrap task definition family/ARN (default: <prefix>-quickwit-bootstrap)")
    p.add_argument("--timeout", type=int, default=600,
                   help="seconds to wait for the task to stop (default: 600)")
    args = p.parse_args()
    args.cluster = args.cluster or f"{args.name_prefix}-cluster"
    args.task_definition = args.task_definition or f"{args.name_prefix}-quickwit-bootstrap"
    return args


def discover_network(ec2, prefix):
    subnets = ec2.describe_subnets(Filters=[{
        "Name": "tag:Name",
        "Values": [f"{prefix}-private-app-*"],
    }])["Subnets"]
    subnet_ids = sorted(s["SubnetId"] for s in subnets)
    if not subnet_ids:
        sys.exit(f"no subnets tagged {prefix}-private-app-* found")

    groups = ec2.describe_security_groups(Filters=[{
        "Name": "group-name",
        "Values": [f"{prefix}-ecs-sg"],
    }])["SecurityGroups"]
    if not groups:
        sys.exit(f"security group {prefix}-ecs-sg not found")
    return subnet_ids, groups[0]["GroupId"]


def print_log_tail(logs, prefix, task_arn, limit=100):
    task_id = task_arn.rsplit("/", 1)[-1]
    log_group = f"/ecs/{prefix}-quickwit"
    stream = f"bootstrap/bootstrap/{task_id}"
    try:
        events = logs.get_log_events(
            logGroupName=log_group, logStreamName=stream,
            limit=limit, startFromHead=False,
        )["events"]
    except ClientError as exc:
        print(f"(could not read logs {log_group} {stream}: {exc.response['Error']['Code']})")
        return
    print(f"--- log tail {log_group} {stream} ---")
    for event in events:
        print(event["message"])
    print("--- end log tail ---")


def main():
    args = parse_args()
    session = boto3.Session(region_name=args.region)
    ecs = session.client("ecs")
    ec2 = session.client("ec2")
    logs = session.client("logs")

    subnet_ids, sg_id = discover_network(ec2, args.name_prefix)
    print(f"cluster={args.cluster} task_definition={args.task_definition}")
    print(f"subnets={subnet_ids} security_group={sg_id}")

    try:
        resp = ecs.run_task(
            cluster=args.cluster,
            taskDefinition=args.task_definition,
            launchType="FARGATE",
            count=1,
            networkConfiguration={
                "awsvpcConfiguration": {
                    "subnets": subnet_ids,
                    "securityGroups": [sg_id],
                    "assignPublicIp": "DISABLED",
                }
            },
        )
    except (BotoCoreError, ClientError) as exc:
        sys.exit(f"run_task failed: {exc}")

    if resp.get("failures"):
        sys.exit(f"run_task failures: {resp['failures']}")
    task_arn = resp["tasks"][0]["taskArn"]
    print(f"started bootstrap task {task_arn}")

    deadline = time.monotonic() + args.timeout
    task = None
    while time.monotonic() < deadline:
        described = ecs.describe_tasks(cluster=args.cluster, tasks=[task_arn])
        if described.get("failures"):
            sys.exit(f"describe_tasks failures: {described['failures']}")
        task = described["tasks"][0]
        status = task["lastStatus"]
        print(f"  status={status}")
        if status == "STOPPED":
            break
        time.sleep(10)
    else:
        sys.exit(f"timed out after {args.timeout}s waiting for bootstrap task; "
                 f"check ECS console / logs for {task_arn}")

    if task.get("stoppedReason"):
        print(f"stoppedReason: {task['stoppedReason']}")
    containers = task.get("containers", [])
    exit_code = containers[0].get("exitCode") if containers else None
    print(f"container exitCode: {exit_code}")
    print_log_tail(logs, args.name_prefix, task_arn)

    if exit_code != 0:
        sys.exit(exit_code if isinstance(exit_code, int) and exit_code != 0 else 1)
    print("quickwit metastore bootstrap OK (role + database ready)")


if __name__ == "__main__":
    main()
