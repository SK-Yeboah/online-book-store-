locals {
  dashboard_name = "${var.name_prefix}-staging"
  period         = 60
}

resource "aws_cloudwatch_dashboard" "staging" {
  dashboard_name = local.dashboard_name

  dashboard_body = jsonencode({
    widgets = [
      # ── ALB ──────────────────────────────────────────────────────────────
      {
        type   = "text"
        x      = 0
        y      = 0
        width  = 24
        height = 1
        properties = {
          markdown = "## ALB / traffic"
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 1
        width  = 8
        height = 6
        properties = {
          title   = "Request count"
          region  = var.aws_region
          view    = "timeSeries"
          stacked = false
          period  = local.period
          stat    = "Sum"
          metrics = [
            ["AWS/ApplicationELB", "RequestCount", "LoadBalancer", var.alb_arn_suffix, { label = "Requests" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 8
        y      = 1
        width  = 8
        height = 6
        properties = {
          title   = "Target response time (p50 / p95 / p99)"
          region  = var.aws_region
          view    = "timeSeries"
          stacked = false
          period  = local.period
          metrics = [
            ["AWS/ApplicationELB", "TargetResponseTime", "LoadBalancer", var.alb_arn_suffix, { stat = "p50", label = "p50" }],
            ["...", { stat = "p95", label = "p95" }],
            ["...", { stat = "p99", label = "p99" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 16
        y      = 1
        width  = 8
        height = 6
        properties = {
          title   = "HTTP errors (5xx)"
          region  = var.aws_region
          view    = "timeSeries"
          stacked = false
          period  = local.period
          stat    = "Sum"
          metrics = [
            ["AWS/ApplicationELB", "HTTPCode_Target_5XX_Count", "LoadBalancer", var.alb_arn_suffix, { label = "Target 5xx", color = "#d62728" }],
            [".", "HTTPCode_ELB_5XX_Count", ".", ".", { label = "ELB 5xx", color = "#ff7f0e" }],
            [".", "HTTPCode_Target_4XX_Count", ".", ".", { label = "Target 4xx", color = "#bcbd22" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 7
        width  = 12
        height = 5
        properties = {
          title  = "Healthy / unhealthy hosts"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/ApplicationELB", "HealthyHostCount", "TargetGroup", var.target_group_arn_suffix, "LoadBalancer", var.alb_arn_suffix, { label = "Healthy", color = "#2ca02c" }],
            [".", "UnHealthyHostCount", ".", ".", ".", ".", { label = "Unhealthy", color = "#d62728" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 7
        width  = 12
        height = 5
        properties = {
          title  = "ALB active connections"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Sum"
          metrics = [
            ["AWS/ApplicationELB", "ActiveConnectionCount", "LoadBalancer", var.alb_arn_suffix],
            [".", "NewConnectionCount", ".", "."],
          ]
        }
      },

      # ── ECS ──────────────────────────────────────────────────────────────
      {
        type   = "text"
        x      = 0
        y      = 12
        width  = 24
        height = 1
        properties = {
          markdown = "## ECS Fargate (`${var.ecs_service_name}`)"
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 13
        width  = 12
        height = 6
        properties = {
          title  = "CPU utilization %"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          yAxis = {
            left = { min = 0, max = 100 }
          }
          metrics = [
            ["AWS/ECS", "CPUUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", var.ecs_service_name],
          ]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 13
        width  = 12
        height = 6
        properties = {
          title  = "Memory utilization %"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          yAxis = {
            left = { min = 0, max = 100 }
          }
          metrics = [
            ["AWS/ECS", "MemoryUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", var.ecs_service_name],
          ]
        }
      },

      # ── RDS ──────────────────────────────────────────────────────────────
      {
        type   = "text"
        x      = 0
        y      = 19
        width  = 24
        height = 1
        properties = {
          markdown = "## RDS MySQL (`${var.db_instance_identifier}`)"
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 20
        width  = 8
        height = 6
        properties = {
          title  = "CPU %"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/RDS", "CPUUtilization", "DBInstanceIdentifier", var.db_instance_identifier],
          ]
        }
      },
      {
        type   = "metric"
        x      = 8
        y      = 20
        width  = 8
        height = 6
        properties = {
          title  = "Database connections"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/RDS", "DatabaseConnections", "DBInstanceIdentifier", var.db_instance_identifier],
          ]
        }
      },
      {
        type   = "metric"
        x      = 16
        y      = 20
        width  = 8
        height = 6
        properties = {
          title  = "Read / write latency"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/RDS", "ReadLatency", "DBInstanceIdentifier", var.db_instance_identifier, { label = "Read" }],
            [".", "WriteLatency", ".", ".", { label = "Write" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 26
        width  = 12
        height = 5
        properties = {
          title  = "Freeable memory"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/RDS", "FreeableMemory", "DBInstanceIdentifier", var.db_instance_identifier],
          ]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 26
        width  = 12
        height = 5
        properties = {
          title  = "Free storage space"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/RDS", "FreeStorageSpace", "DBInstanceIdentifier", var.db_instance_identifier],
          ]
        }
      },

      # ── Redis ────────────────────────────────────────────────────────────
      {
        type   = "text"
        x      = 0
        y      = 31
        width  = 24
        height = 1
        properties = {
          markdown = "## ElastiCache Redis serverless (`${var.redis_cache_name}`)"
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 32
        width  = 8
        height = 6
        properties = {
          title  = "Bytes used for cache"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/ElastiCache", "BytesUsedForCache", "clusterId", var.redis_cache_name],
          ]
        }
      },
      {
        type   = "metric"
        x      = 8
        y      = 32
        width  = 8
        height = 6
        properties = {
          title  = "Current connections"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Average"
          metrics = [
            ["AWS/ElastiCache", "CurrConnections", "clusterId", var.redis_cache_name],
          ]
        }
      },
      {
        type   = "metric"
        x      = 16
        y      = 32
        width  = 8
        height = 6
        properties = {
          title  = "ECPU (processing units)"
          region = var.aws_region
          view   = "timeSeries"
          period = local.period
          stat   = "Sum"
          metrics = [
            ["AWS/ElastiCache", "ElastiCacheProcessingUnits", "clusterId", var.redis_cache_name],
          ]
        }
      },

      # ── Logs shortcut ────────────────────────────────────────────────────
      {
        type   = "text"
        x      = 0
        y      = 38
        width  = 24
        height = 2
        properties = {
          markdown = join("\n", [
            "## Logs",
            "CloudWatch Logs → **${var.log_group_name}**",
            "CLI: `aws logs tail ${var.log_group_name} --follow --region ${var.aws_region}`",
          ])
        }
      },
    ]
  })
}

# Optional high-signal alarms (no SNS — visible in CloudWatch Alarms console)
resource "aws_cloudwatch_metric_alarm" "alb_5xx" {
  alarm_name          = "${var.name_prefix}-alb-target-5xx"
  alarm_description   = "ALB target 5xx > 5 in 5 minutes"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "HTTPCode_Target_5XX_Count"
  namespace           = "AWS/ApplicationELB"
  period              = 300
  statistic           = "Sum"
  threshold           = 5
  treat_missing_data  = "notBreaching"

  dimensions = {
    LoadBalancer = var.alb_arn_suffix
  }

  tags = var.tags
}

resource "aws_cloudwatch_metric_alarm" "ecs_cpu" {
  alarm_name          = "${var.name_prefix}-ecs-cpu-high"
  alarm_description   = "ECS service CPU > 80% for 10 minutes"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "CPUUtilization"
  namespace           = "AWS/ECS"
  period              = 300
  statistic           = "Average"
  threshold           = 80
  treat_missing_data  = "notBreaching"

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.ecs_service_name
  }

  tags = var.tags
}

resource "aws_cloudwatch_metric_alarm" "rds_cpu" {
  alarm_name          = "${var.name_prefix}-rds-cpu-high"
  alarm_description   = "RDS CPU > 80% for 10 minutes"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "CPUUtilization"
  namespace           = "AWS/RDS"
  period              = 300
  statistic           = "Average"
  threshold           = 80
  treat_missing_data  = "notBreaching"

  dimensions = {
    DBInstanceIdentifier = var.db_instance_identifier
  }

  tags = var.tags
}
