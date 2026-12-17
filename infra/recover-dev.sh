#!/usr/bin/env bash
# Phuc hoi env dev sau khi mot phan resource bi xoa ngoai Terraform
# (nuke service doc lap). Data khong can giu nguyen.
# Dung: AWS_ACCESS_KEY_ID=... AWS_SECRET_ACCESS_KEY=... ./infra/recover-dev.sh
# Khong ghi credential vao file. Can terraform tren PATH hoac TF=/path/terraform.
set -euo pipefail
TF="${TF:-terraform}"
cd "$(dirname "$0")/terraform/envs/dev"
"$TF" init -backend-config=backend.hcl -input=false
# 1. Dong bo state voi thuc te: resource da bi xoa ngoai se bi loai khoi state.
"$TF" apply -refresh-only -auto-approve -input=false
# 2. Tao lai phan con thieu / sua phan lech.
"$TF" plan -input=false -out=tfplan-recover
"$TF" apply -input=false tfplan-recover
"$TF" output
echo "Sau phuc hoi can lam lai: push image backend vao ECR (neu repo/task bi xoa),"
echo "sync frontend len S3 + CloudFront invalidation, cap nhat redirect URI IdP"
echo "neu CloudFront endpoint doi. Xem infra/DEPLOY-DEV.md muc 4-6."
