package cn.edu.campus.system;

import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;

@RestController
class StatusController {
    private final JdbcTemplate db;
    StatusController(JdbcTemplate db){this.db=db;}
    @GetMapping("/api/v1/system/status")
    Object status(){return Map.of("users",db.queryForObject("select count(*) from sys_user where enabled",Integer.class),
        "grants",db.queryForObject("select count(*) from sys_data_permission where enabled",Integer.class),
        "events",db.queryForObject("select count(*) from sys_operation_log",Integer.class));}
}
