package cn.edu.campus.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class Tokens {
    private final SecretKey key;
    public Tokens(@Value("${campus.secret}") String secret) {
        key=secret.isBlank()?Keys.secretKeyFor(SignatureAlgorithm.HS256):Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
    public String issue(String name,Instant expiry) {
        return Jwts.builder().setSubject(name).setIssuer("campus-qa")
            .setIssuedAt(new Date()).setExpiration(Date.from(expiry)).signWith(key).compact();
    }
    public String verify(String token) {
        try {
            return Jwts.parserBuilder().requireIssuer("campus-qa").setSigningKey(key).build()
                .parseClaimsJws(token).getBody().getSubject();
        } catch (JwtException | IllegalArgumentException ex) { return null; }
    }
}
