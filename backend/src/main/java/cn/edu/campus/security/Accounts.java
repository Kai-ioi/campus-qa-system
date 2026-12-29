package cn.edu.campus.security;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Accounts implements ApplicationRunner {
    public static final String OK="OK", DENIED="DENIED", FAIL="FAIL";
    public record Identity(String userId,String username,List<String> roles,List<String> departmentIds,boolean demo) {}
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    @Value("${campus.demo}") private boolean demo;
    @Value("${campus.demo-password}") private String seedPassword;

    public Accounts(JdbcTemplate db) { this.db=db; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        if (!demo) return;
        if (seedPassword.length()<10) throw new IllegalStateException("DEMO_PASSWORD requires at least 10 characters");
        for (String name: List.of("student01","student02","student03","academic01","library01","coordinator01","admin01")) {
            if (!db.queryForList("select id from sys_user where login_name=?",name).isEmpty()) continue;
            int role = name.startsWith("student") ? 1 : name.equals("admin01") ? 4 : name.equals("coordinator01") ? 3 : 2;
            db.update("insert into sys_user(login_name,password_hash,is_demo) values (?,?,true)", name,passwords.encode(seedPassword));
            Long id=db.queryForObject("select id from sys_user where login_name=?",Long.class,name);
            db.update("insert into sys_user_role values (?,?)",id,role);
            if (role==2) {
                int dept=name.equals("academic01")?1:2;
                for(String action : List.of("READ","PUBLISH","FEEDBACK"))
                    db.update("insert into sys_data_permission(user_id,department_id,category_id,action_code) values(?,?,?,?)",id,dept,dept,action);
            }
        }
    }

    public Identity login(String name, String password) {
        var hashes=db.queryForList("select password_hash from sys_user where login_name=?",String.class,name);
        return !hashes.isEmpty() && passwords.matches(password,hashes.getFirst()) ? current(name) : null;
    }
    public Identity current(String name) {
        var rows=db.queryForList("select id,is_demo from sys_user where login_name=? and enabled=true and (is_demo=false or ?)",name,demo);
        if(rows.isEmpty()) return null;
        var row=rows.getFirst();
        Object id=row.get("id");
        var roles=db.queryForList("select r.code from sys_user_role u join sys_role r on u.role_id=r.id where u.user_id=?",String.class,id);
        var depts=db.queryForList("select distinct d.id from sys_data_permission p join sys_department d on p.department_id=d.id where p.enabled=true and d.enabled=true and p.user_id=?",String.class,id);
        return roles.isEmpty()?null:new Identity(id.toString(),name,roles,depts,(boolean)row.get("is_demo"));
    }
    public void audit(Identity u,String action,String result,String requestId) {
        db.update("insert into sys_operation_log(actor_id,event,result,request_id) values(?,?,?,?)",u==null?null:Long.valueOf(u.userId()),action,result,requestId);
    }
}
