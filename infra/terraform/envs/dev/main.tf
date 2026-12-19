# Moi truong dev: ghep network + database + backend + frontend.
terraform {
  required_version = ">= 1.9, < 2.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.70"
    }
  }

  # State o S3 (bootstrap tao bucket + bang khoa). Dien gia tri qua
  # -backend-config=backend.hcl (file local, gitignore; xem backend.hcl.example).
  backend "s3" {}
}

provider "aws" {
  region = var.region

  default_tags {
    tags = local.tags
  }
}

data "aws_caller_identity" "current" {}

locals {
  name = "${var.project}-${var.environment}"
  tags = {
    Project     = var.project
    Environment = var.environment
    ManagedBy   = "terraform"
  }
}

module "network" {
  source = "../../modules/network"

  name              = local.name
  region            = var.region
  vpc_cidr          = var.vpc_cidr
  nat_gateway_count = var.nat_gateway_count
  tags              = local.tags
}

module "database" {
  source = "../../modules/database"

  name                      = local.name
  vpc_id                    = module.network.vpc_id
  subnet_ids                = module.network.private_db_subnet_ids
  backend_security_group_id = module.backend.ecs_security_group_id
  # Quickwit metastore lives on this RDS instance.
  # NOTE: ternary on var.enable_quickwit, not length(module.quickwit):
  # length() on the module object depends on the module-close node (all
  # resources incl. the metastore secret -> RDS) and creates a cycle.
  additional_client_security_group_ids = var.enable_quickwit ? [module.quickwit[0].security_group_id] : []

  instance_class               = var.db_instance_class
  allocated_storage            = var.db_allocated_storage
  multi_az                     = var.db_multi_az
  backup_retention_period      = var.db_backup_retention_period
  deletion_protection          = var.db_deletion_protection
  skip_final_snapshot          = var.db_skip_final_snapshot
  performance_insights_enabled = var.db_performance_insights
  tags                         = local.tags
}

module "backend" {
  source = "../../modules/backend"

  name               = local.name
  region             = var.region
  account_id         = data.aws_caller_identity.current.account_id
  vpc_id             = module.network.vpc_id
  public_subnet_ids  = module.network.public_subnet_ids
  private_subnet_ids = module.network.private_app_subnet_ids

  db_address           = module.database.address
  db_port              = module.database.port
  db_name              = module.database.db_name
  db_master_secret_arn = module.database.master_user_secret_arn

  image_tag           = var.image_tag
  task_cpu            = var.task_cpu
  task_memory         = var.task_memory
  desired_count       = var.desired_count
  autoscaling_enabled = var.autoscaling_enabled
  autoscaling_max     = var.autoscaling_max
  extra_environment   = merge(var.extra_environment, module.channel_test.ecs_environment, length(module.ses_mail) > 0 ? module.ses_mail[0].ecs_environment : {}, var.enable_quickwit ? module.quickwit[0].ecs_environment : {})
  extra_secrets       = merge(module.channel_test.ecs_secrets, length(module.ses_mail) > 0 ? module.ses_mail[0].ecs_secrets : {}, var.enable_quickwit ? module.quickwit[0].ecs_secrets : {})
  extra_secret_arns   = concat(module.channel_test.ecs_secret_arns, length(module.ses_mail) > 0 ? module.ses_mail[0].ecs_secret_arns : [], var.enable_quickwit ? module.quickwit[0].ecs_secret_arns : [])
  extra_kms_key_arns  = module.channel_test.ecs_kms_key_arns
  alarm_email         = var.alarm_email
  # Phuc hoi sau khi bi xoa ngoai Terraform (nuke): cho phep don sach
  # bucket/ECR con du lieu de destroy/recreate khong ket.
  force_delete_ecr      = true
  force_destroy_buckets = true
  tags                  = local.tags
}

module "frontend" {
  source = "../../modules/frontend"

  name                  = local.name
  account_id            = data.aws_caller_identity.current.account_id
  alb_dns_name          = module.backend.alb_dns_name
  force_destroy_buckets = true
  tags                  = local.tags
}

# Channel/Event real-AWS test (SQS/SNS/MSK). Both toggles default false:
# plan with defaults must show no channel-test resources and no ECS env diff.
# enable_msk=true costs ~USD 84/month + storage if left running; after the
# test set it back to false and apply to destroy MSK (see test plan doc).
module "channel_test" {
  source = "../../modules/channel-test"

  name                  = local.name
  enable_channel_test   = var.enable_channel_test
  enable_msk            = var.enable_msk
  region                = var.region
  vpc_id                = module.network.vpc_id
  private_subnet_ids    = module.network.private_app_subnet_ids
  ecs_security_group_id = module.backend.ecs_security_group_id
  task_role_name        = module.backend.task_role_name
  tags                  = local.tags
}

# Amazon SES SMTP sender for the notification module. Sandbox limits
# sending to verified identities until production access is granted.
module "ses_mail" {
  source = "../../modules/ses-mail"
  count  = var.ses_sender_email != "" ? 1 : 0

  name         = local.name
  region       = var.region
  sender_email = var.ses_sender_email
  tags         = local.tags
}

# Quickwit audit/event index: single-node ECS Fargate, splits on S3,
# metastore DB on the existing RDS. enable_quickwit=false removes all of
# it and merges no env/secrets into the backend (app default: disabled).
# First deploy pulls quickwit/quickwit:0.9.3 from Docker Hub through NAT;
# the module also creates an ECR repo for mirroring (recover-dev.sh).
module "quickwit" {
  source = "../../modules/quickwit"
  count  = var.enable_quickwit ? 1 : 0

  name               = local.name
  region             = var.region
  account_id         = data.aws_caller_identity.current.account_id
  vpc_id             = module.network.vpc_id
  vpc_cidr           = var.vpc_cidr
  private_subnet_ids = module.network.private_app_subnet_ids
  # Plain string, not module.backend output: backend consumes quickwit
  # ecs_environment, so referencing backend outputs here must stay limited
  # to the SG (which does not depend on quickwit) to avoid a cycle.
  cluster_name               = "${local.name}-cluster"
  backend_security_group_id  = module.backend.ecs_security_group_id
  database_security_group_id = module.database.security_group_id
  db_address                 = module.database.address
  db_port                    = module.database.port
  db_master_secret_arn       = module.database.master_user_secret_arn
  image                      = var.quickwit_image
  task_cpu                   = var.quickwit_task_cpu
  task_memory                = var.quickwit_task_memory
  desired_count              = var.quickwit_desired_count
  tags                       = local.tags
}
