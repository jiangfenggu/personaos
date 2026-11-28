package com.personaos.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 测试可真正关闭后台调度，避免临时数据库销毁后恢复任务仍访问旧容器。正常运行默认开启。 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(
    name = "spring.task.scheduling.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class SchedulingConfiguration {}
