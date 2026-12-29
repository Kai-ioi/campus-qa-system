package cn.edu.campus.security;

import cn.edu.campus.common.Errors;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class SecurityConfig {
    @Bean
    SecurityFilterChain chain(HttpSecurity http,Accounts accounts,Tokens tokens,ObjectMapper mapper) throws Exception {
        var filter=new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws IOException,ServletException {
                String id=req.getHeader("X-Request-Id");
                if(id==null||!id.matches("[a-zA-Z0-9_-]{1,64}")) id=UUID.randomUUID().toString();
                req.setAttribute("trace",id);res.setHeader("X-Request-Id",id);
                String h=req.getHeader("Authorization");
                if(h!=null&&h.startsWith("Bearer ")) {
                    String name=tokens.verify(h.substring(7));
                    var u=name==null?null:accounts.current(name);
                    if(u!=null) SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(u,null,u.roles().stream().map(r->new SimpleGrantedAuthority("ROLE_"+r)).toList()));
                }
                chain.doFilter(req,res);
            }
        };
        // No credentials in cookies. Requests must explicitly supply a Bearer token.
        return http.csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(filter,UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(a->a
                .requestMatchers("/","/index.html","/assets/**","/api/v1/auth/login","/api/v1/health","/error").permitAll()
                .requestMatchers("/api/v1/auth/me","/api/v1/evidence/**").authenticated()
                .requestMatchers("/api/v1/documents/**","/api/v1/versions/**").hasRole("MAINTAINER")
                .requestMatchers("/api/v1/recommendations/manage/**").hasRole("MAINTAINER")
                .requestMatchers("/api/v1/questions/**","/api/v1/sessions/**","/api/v1/recommendations","/api/v1/feedback/mine","/api/v1/feedback").hasRole("STUDENT")
                .requestMatchers("/api/v1/feedback/work","/api/v1/feedback/*/start","/api/v1/feedback/*/resolve").hasRole("MAINTAINER")
                .requestMatchers("/api/v1/feedback/unassigned","/api/v1/feedback/*/assign").hasRole("COORDINATOR")
                .requestMatchers("/api/v1/system/**").hasRole("ADMIN").anyRequest().denyAll())
            .exceptionHandling(e->e.authenticationEntryPoint((q,s,x)->Errors.send(mapper,q,s,401))
                .accessDeniedHandler((q,s,x)->{
                    var a=SecurityContextHolder.getContext().getAuthentication();
                    if(a!=null && a.getPrincipal() instanceof Accounts.Identity id)
                        accounts.audit(id,"ACCESS_DENIED",Accounts.DENIED,String.valueOf(q.getAttribute("trace")));
                    Errors.send(mapper,q,s,403);
                })).build();
    }
}
