#!/usr/bin/env python3
"""Verify Quickwit audit index from inside the VPC (no public exposure).

Runs a one-off ECS task (the bootstrap task definition, whose security
group the Quickwit SG already trusts via the backend SG) that talks to
http://quickwit.orchestrate-dev.local:7280 with wget:
  full   create audit-events-v1 if missing (same strict config the
         backend relay sends), ingest 3 marker docs (tenant verify-a
         x2, verify-b x1), search per tenant, aggregate, describe.
  search re-run only the searches for a previous marker (restart /
         recover proof: splits on S3 + metastore survive task loss).

Usage: PYTHONPATH=<boto3> python3 infra/quickwit-verify.py [full|search] [marker]
Exit code is the one-off container's exit code.
"""
import json
import sys
import time

import boto3

REGION = "ap-southeast-1"
CLUSTER = "orchestrate-dev-cluster"
TASK_DEFINITION = "orchestrate-dev-quickwit-bootstrap"
LOG_GROUP = "/ecs/orchestrate-dev-quickwit"
BASE = "http://quickwit.orchestrate-dev.local:7280"
INDEX = "audit-events-v1"

# Mirrors QuickwitClient.indexConfig (backend) so the index created
# here is byte-equivalent in meaning to the one the relay creates.
INDEX_CONFIG = {
    "version": "0.9",
    "index_id": INDEX,
    "doc_mapping": {
        "mode": "strict",
        "timestamp_field": "occurred_at",
        "tag_fields": ["tenant_id", "category", "outcome"],
        "field_mappings": [
            *[{"name": n, "type": "text", "tokenizer": "raw",
               "fast": True, "stored": True}
              for n in ["event_id", "tenant_id", "category", "action",
                        "actor_type", "actor_id", "resource_type",
                        "resource_id", "outcome"]],
            {"name": "audit_id", "type": "u64", "fast": True,
             "stored": True},
            {"name": "occurred_at", "type": "datetime",
             "input_formats": ["rfc3339"], "output_format": "rfc3339",
             "precision": "milliseconds", "fast": True, "stored": True},
            {"name": "detail", "type": "text", "tokenizer": "default",
             "record": "position", "stored": True},
            {"name": "correlation_id", "type": "text",
             "tokenizer": "raw", "fast": False, "stored": True},
            {"name": "attributes", "type": "json", "tokenizer": "raw",
             "stored": True},
        ],
    },
    "indexing_settings": {"commit_timeout_secs": 10,
                          "resources": {"heap_size": 268435456}},
    "retention": {"period": "365 days", "schedule": "daily"},
}


def docs(marker, now):
    base = {"category": "CONFIG", "actor_type": "SYSTEM",
            "resource_type": "quickwit-verify", "outcome": "SUCCESS",
            "occurred_at": now, "attributes": {}}
    return [
        {**base, "event_id": f"verify-{marker}-a1", "audit_id": 900001,
         "tenant_id": "verify-a", "action": "quickwit.verify",
         "actor_id": "verify", "resource_id": marker,
         "detail": f"quickwit verify marker {marker} alpha"},
        {**base, "event_id": f"verify-{marker}-a2", "audit_id": 900002,
         "tenant_id": "verify-a", "action": "quickwit.verify",
         "actor_id": "verify", "resource_id": marker,
         "detail": f"quickwit verify marker {marker} beta"},
        {**base, "event_id": f"verify-{marker}-b1", "audit_id": 900003,
         "tenant_id": "verify-b", "action": "quickwit.verify",
         "actor_id": "verify", "resource_id": marker,
         "detail": f"quickwit verify marker {marker} gamma"},
    ]


def shell_script(mode, marker):
    now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    ndjson = "\n".join(json.dumps(d) for d in docs(marker, now))
    search_a = json.dumps({
        "query": f"tenant_id:verify-a AND detail:{marker}",
        "max_hits": 10})
    search_b = json.dumps({
        "query": f"tenant_id:verify-b AND detail:{marker}",
        "max_hits": 10})
    search_cross = json.dumps({
        "query": f"tenant_id:verify-a AND detail:gamma",
        "max_hits": 10})
    agg = json.dumps({
        "query": f"detail:{marker}", "max_hits": 0,
        "aggs": {"by_tenant": {"terms": {"field": "tenant_id",
                                         "size": 10}},
                 "by_day": {"date_histogram": {
                     "field": "occurred_at", "fixed_interval": "1d"}}}})
    lines = [
        "set -eu",
        f"BASE={BASE}",
        'echo "== health =="',
        'wget -qO- "$BASE/health/readyz"; echo',
    ]
    if mode == "full":
        lines += [
            'echo "== ensure index =="',
            f'if wget -qO- "$BASE/api/v1/indexes/{INDEX}" >/dev/null 2>&1; '
            'then echo "index exists"; else '
            f"wget -qO- --header='Content-Type: application/json' "
            f"--post-data='{json.dumps(INDEX_CONFIG)}' "
            '"$BASE/api/v1/indexes"; echo; fi',
            'echo "== ingest =="',
            f"cat > /tmp/docs.ndjson <<'EOF'\n{ndjson}\nEOF",
            f'wget -qO- --header="Content-Type: application/x-ndjson" '
            f'--post-file=/tmp/docs.ndjson '
            f'"$BASE/api/v1/{INDEX}/ingest?commit=wait_for"; echo',
        ]
    lines += [
        'echo "== search tenant verify-a (expect 2) =="',
        f"wget -qO- --header='Content-Type: application/json' "
        f"--post-data='{search_a}' \"$BASE/api/v1/{INDEX}/search\"; echo",
        'echo "== search tenant verify-b (expect 1) =="',
        f"wget -qO- --header='Content-Type: application/json' "
        f"--post-data='{search_b}' \"$BASE/api/v1/{INDEX}/search\"; echo",
        'echo "== cross-tenant probe verify-a+gamma (expect 0) =="',
        f"wget -qO- --header='Content-Type: application/json' "
        f"--post-data='{search_cross}' \"$BASE/api/v1/{INDEX}/search\"; echo",
        'echo "== aggregation by tenant/day =="',
        f"wget -qO- --header='Content-Type: application/json' "
        f"--post-data='{agg}' \"$BASE/api/v1/{INDEX}/search\"; echo",
        'echo "== describe =="',
        f'wget -qO- "$BASE/api/v1/indexes/{INDEX}/describe"; echo',
        'echo "VERIFY DONE"',
    ]
    return "\n".join(lines)


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "full"
    marker = sys.argv[2] if len(sys.argv) > 2 else \
        "m" + time.strftime("%Y%m%d%H%M%S", time.gmtime())
    print(f"mode={mode} marker={marker}")
    ecs = boto3.client("ecs", region_name=REGION)
    ec2 = boto3.client("ec2", region_name=REGION)
    subnets = [s["SubnetId"] for s in ec2.describe_subnets(Filters=[
        {"Name": "tag:Name",
         "Values": ["orchestrate-dev-private-app-*"]}])["Subnets"]]
    sg = ec2.describe_security_groups(Filters=[
        {"Name": "group-name",
         "Values": ["orchestrate-dev-ecs-sg"]}])["SecurityGroups"][0]
    resp = ecs.run_task(
        cluster=CLUSTER, taskDefinition=TASK_DEFINITION,
        launchType="FARGATE", count=1,
        networkConfiguration={"awsvpcConfiguration": {
            "subnets": subnets, "securityGroups": [sg["GroupId"]],
            "assignPublicIp": "DISABLED"}},
        overrides={"containerOverrides": [{
            "name": "bootstrap",
            # Task definition entryPoint is ["sh", "-c"], so the
            # override command is the script itself.
            "command": [shell_script(mode, marker)]}]})
    task = resp["tasks"][0]["taskArn"]
    print("started verify task", task)
    while True:
        desc = ecs.describe_tasks(cluster=CLUSTER, tasks=[task])["tasks"][0]
        print("  status=" + desc["lastStatus"])
        if desc["lastStatus"] == "STOPPED":
            break
        time.sleep(10)
    container = desc["containers"][0]
    print("container exitCode:", container.get("exitCode"))
    task_id = task.rsplit("/", 1)[-1]
    logs = boto3.client("logs", region_name=REGION)
    stream = f"bootstrap/bootstrap/{task_id}"
    for attempt in range(6):
        try:
            events = logs.get_log_events(
                logGroupName=LOG_GROUP, logStreamName=stream,
                startFromHead=True)["events"]
            break
        except logs.exceptions.ResourceNotFoundException:
            time.sleep(5)
    else:
        events = []
    for event in events:
        print(event["message"])
    sys.exit(container.get("exitCode") or 0)


if __name__ == "__main__":
    main()
