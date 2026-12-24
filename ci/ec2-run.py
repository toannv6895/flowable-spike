#!/usr/bin/env python3
"""Run the pipeline on the shared EC2 box via SSM + a temp S3 bucket.

The box is SSM-only (no SSH). This uploads ci/ as a tarball through a
short-lived private bucket with presigned URLs, runs pipeline.sh as
ec2-user (who owns the GitHub deploy key and the Maven cache), fetches
manifest + stage logs back, and deletes the bucket. No credentials in
code: boto3 uses the local AWS profile; presigned URLs live 2h and are
never printed.

Usage:
  ec2-run.py --sha <sha> [--instance i-...] [--tier module|full|release]
             [--rollback-drill] [--out evidence/ec2-run]
Requires boto3 (any venv). Exit code mirrors the pipeline.
"""
import argparse
import os
import sys
import tarfile
import time
import uuid

import boto3
from botocore.config import Config

REGION = "ap-southeast-1"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sha", required=True)
    ap.add_argument("--instance", default="i-06cd4156cc73737eb")
    ap.add_argument("--tier", default="module", choices=["module", "full", "release"])
    ap.add_argument("--rollback-drill", action="store_true")
    ap.add_argument("--out", default="evidence/ec2-run")
    ap.add_argument("--remote-dir", default="/home/ec2-user/ci-release-ci")
    args = ap.parse_args()

    ci_dir = os.path.dirname(os.path.abspath(__file__))
    os.makedirs(args.out, exist_ok=True)
    tar_path = os.path.join(args.out, "ci.tgz")
    with tarfile.open(tar_path, "w:gz") as tar:
        tar.add(ci_dir, arcname="ci")

    s3 = boto3.client("s3", region_name=REGION,
                      endpoint_url="https://s3.ap-southeast-1.amazonaws.com",
                      config=Config(s3={"addressing_style": "virtual"}))
    bucket = "prodready-ci-" + uuid.uuid4().hex[:16]
    s3.create_bucket(Bucket=bucket,
                     CreateBucketConfiguration={"LocationConstraint": REGION})
    print(f"temp bucket created (deleted at end)")
    try:
        s3.upload_file(tar_path, bucket, "ci.tgz")
        get_ci = s3.generate_presigned_url(
            "get_object", Params={"Bucket": bucket, "Key": "ci.tgz"},
            ExpiresIn=7200)
        put_log = s3.generate_presigned_url(
            "put_object", Params={"Bucket": bucket, "Key": "pipeline.log"},
            ExpiresIn=7200)
        put_evidence = s3.generate_presigned_url(
            "put_object", Params={"Bucket": bucket, "Key": "evidence.tgz"},
            ExpiresIn=7200)
        drill = "1" if (args.rollback_drill or args.tier == "release") else "0"
        remote = args.remote_dir
        script = f"""#!/bin/bash
set -u
mkdir -p {remote}
curl -fsS -o {remote}/ci.tgz '{get_ci}'
tar -xzf {remote}/ci.tgz -C {remote}
chmod +x {remote}/ci/*.sh {remote}/ci/*.py
cd {remote}
SRC_MODE=git GIT_SHA={args.sha} TEST_TIER={args.tier} \\
  ROLLBACK_DRILL={drill} DEPLOY=1 \\
  WORK_DIR={remote}/work \\
  STAGING_DIR=/home/ec2-user/ci-release-staging \\
  STAGING_PORT=18191 STATIC_PORT=18192 \\
  MVN=mvn \\
  bash ci/pipeline.sh
rc=$?
echo "PIPELINE_EXIT=$rc"
tar -czf {remote}/evidence.tgz -C {remote}/work manifest.json logs \\
  artifacts/latest-bundle.txt 2>/dev/null || true
curl -fsS -T {remote}/evidence.tgz '{put_evidence}' || echo "evidence upload FAILED"
exit $rc
"""
        s3.put_object(Bucket=bucket, Key="run.sh", Body=script.encode())
        get_run = s3.generate_presigned_url(
            "get_object", Params={"Bucket": bucket, "Key": "run.sh"},
            ExpiresIn=7200)
        cmd = (f"curl -fsS -o /tmp/prodready-run.sh '{get_run}' && "
               f"sudo -u ec2-user bash /tmp/prodready-run.sh "
               f"> /tmp/prodready-pipeline.log 2>&1; rc=$?; "
               f"curl -fsS -T /tmp/prodready-pipeline.log '{put_log}'; "
               f"tail -n 30 /tmp/prodready-pipeline.log; exit $rc")
        ssm = boto3.client("ssm", region_name=REGION)
        resp = ssm.send_command(
            InstanceIds=[args.instance], DocumentName="AWS-RunShellScript",
            Parameters={"commands": [cmd], "executionTimeout": ["7200"]},
            TimeoutSeconds=3600)
        cid = resp["Command"]["CommandId"]
        print(f"ssm command {cid} (polling; pipeline output at end)")
        started = time.time()
        while True:
            time.sleep(20)
            inv = ssm.get_command_invocation(CommandId=cid,
                                             InstanceId=args.instance)
            status = inv["Status"]
            print(f"  {status} elapsed={int(time.time()-started)}s", flush=True)
            if status in ("Success", "Failed", "Cancelled", "TimedOut"):
                print(inv.get("StandardOutputContent", "")[-4000:])
                err = inv.get("StandardErrorContent", "")
                if err:
                    print("STDERR:", err[-2000:])
                break
        for key, name in (("pipeline.log", "pipeline.log"),
                          ("evidence.tgz", "evidence.tgz")):
            try:
                s3.download_file(bucket, key, os.path.join(args.out, name))
                print(f"fetched {name} "
                      f"({os.path.getsize(os.path.join(args.out, name))} bytes)")
            except Exception as exc:  # noqa: BLE001
                print(f"could not fetch {name}: {exc}")
        return 0 if status == "Success" else 1
    finally:
        for obj in s3.list_objects_v2(Bucket=bucket).get("Contents", []):
            s3.delete_object(Bucket=bucket, Key=obj["Key"])
        s3.delete_bucket(Bucket=bucket)
        print("temp bucket deleted")


if __name__ == "__main__":
    sys.exit(main())
