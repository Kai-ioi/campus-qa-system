package cn.edu.campus.session;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 启用后台到期清理（T15）。 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
