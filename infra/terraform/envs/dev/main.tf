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
  extra_environment   = var.extra_environment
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
