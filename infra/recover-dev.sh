#!/usr/bin/env bash
# Phuc hoi env dev sau khi mot phan resource bi xoa ngoai Terraform
# (nuke service doc lap). Data khong can giu nguyen.
# Dung: AWS_ACCESS_KEY_ID=... AWS_SECRET_ACCESS_KEY=... ./infra/recover-dev.sh
# Khong ghi credential vao file. Can terraform tren PATH hoac TF=/path/terraform.
#
# Khong co terraform.tfvars: apply phai truyen image_tag backend dang chay
# + enable_channel_test, neu khong plan se keo backend ve tag "latest" va
# destroy SQS/SNS channel-test. Override qua env khi tag doi:
#   IMAGE_TAG=<tag> ENABLE_CHANNEL_TEST=true ./infra/recover-dev.sh
set -euo pipefail
TF="${TF:-terraform}"
IMAGE_TAG="${IMAGE_TAG:-redeploy-20261219k}"
ENABLE_CHANNEL_TEST="${ENABLE_CHANNEL_TEST:-true}"
AWS_REGION="${AWS_REGION:-ap-southeast-1}"
INFRA_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$INFRA_DIR/terraform/envs/dev"
"$TF" init -backend-config=backend.hcl -input=false
# 1. Dong bo state voi thuc te: resource da bi xoa ngoai se bi loai khoi state.
"$TF" apply -refresh-only -auto-approve -input=false
# 2. Tao lai phan con thieu / sua phan lech.
"$TF" plan -input=false -out=tfplan-recover \
  -var "image_tag=$IMAGE_TAG" \
  -var "enable_channel_test=$ENABLE_CHANNEL_TEST"
"$TF" apply -input=false tfplan-recover
"$TF" output

# 3. Quickwit: mirror image vao ECR (neu co crane) de lan sau khong phu
# thuoc Docker Hub. Khong lam recover fail neu mirror loi.
QUICKWIT_ECR="$("$TF" output -raw quickwit_ecr_repository_url 2>/dev/null || true)"
if [ -n "$QUICKWIT_ECR" ]; then
  if command -v crane >/dev/null 2>&1; then
    if crane manifest "$QUICKWIT_ECR:0.9.3" >/dev/null 2>&1; then
      echo "Quickwit image da co trong ECR ($QUICKWIT_ECR:0.9.3), bo qua mirror."
    elif crane copy docker.io/quickwit/quickwit:0.9.3 "$QUICKWIT_ECR:0.9.3"; then
      echo "Da mirror Quickwit vao ECR. Doi sang ECR bang:"
      echo "  terraform apply -var image_tag=$IMAGE_TAG -var enable_channel_test=$ENABLE_CHANNEL_TEST -var quickwit_image=$QUICKWIT_ECR:0.9.3"
    else
      echo "CANH BAO: crane copy Quickwit vao ECR that bai (thuong do chua login ECR)."
      echo "  aws ecr get-login-password --region $AWS_REGION | crane auth login ${QUICKWIT_ECR%%/*} -u AWS --password-stdin"
      echo "  crane copy docker.io/quickwit/quickwit:0.9.3 $QUICKWIT_ECR:0.9.3"
      echo "Service van chay bang image Docker Hub qua NAT trong luc cho mirror."
    fi
  else
    echo "Khong co crane: bo qua mirror Quickwit vao ECR (service dung Docker Hub qua NAT)."
    echo "Mirror tay sau: crane copy docker.io/quickwit/quickwit:0.9.3 $QUICKWIT_ECR:0.9.3"
  fi

  # 4. Quickwit metastore bootstrap (role + database tren RDS). Idempotent.
  if command -v python3 >/dev/null 2>&1 && python3 -c 'import boto3' >/dev/null 2>&1; then
    python3 "$INFRA_DIR/quickwit-bootstrap.py" --region "$AWS_REGION"
  else
    echo "CANH BAO: thieu python3/boto3, chua chay Quickwit metastore bootstrap."
    echo "Cai boto3 roi chay: python3 infra/quickwit-bootstrap.py --region $AWS_REGION"
    echo "(Backend image moi cung tu bootstrap khi start neu QUICKWIT_METASTORE_BOOTSTRAP_ENABLED=true.)"
  fi
  echo "Sau bootstrap: dam bao backend da rebuild/redeploy voi code Quickwit,"
  echo "relay se tu tao index; nap lai audit cu bang POST /api/hub/audit-index/rebuild."
fi

echo "Sau phuc hoi can lam lai: push image backend vao ECR (neu repo/task bi xoa),"
echo "sync frontend len S3 + CloudFront invalidation, cap nhat redirect URI IdP"
echo "neu CloudFront endpoint doi. Xem infra/DEPLOY-DEV.md muc 4-6 va muc Quickwit."
