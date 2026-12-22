output "dashboard_name" {
  value = aws_cloudwatch_dashboard.staging.dashboard_name
}

output "dashboard_url" {
  description = "Open this in the browser (signed into the AWS account)"
  value       = "https://${var.aws_region}.console.aws.amazon.com/cloudwatch/home?region=${var.aws_region}#dashboards:name=${aws_cloudwatch_dashboard.staging.dashboard_name}"
}

output "alarm_names" {
  value = [
    aws_cloudwatch_metric_alarm.alb_5xx.alarm_name,
    aws_cloudwatch_metric_alarm.ecs_cpu.alarm_name,
    aws_cloudwatch_metric_alarm.rds_cpu.alarm_name,
  ]
}
