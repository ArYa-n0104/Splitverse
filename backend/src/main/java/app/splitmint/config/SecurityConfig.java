package app.splitmint.config;

import app.splitmint.security.RateLimitFilter;
import java.util.Map;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

@Configuration
public class SecurityConfig {

    /** Same-origin only. No inline scripts, no third-party anything, no framing. */
    static final String CSP = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self'",
            "img-src 'self' data: blob:",
            "font-src 'self'",
            "connect-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    @Bean
    SecurityFilterChain api(HttpSecurity http, RateLimitFilter rateLimit) throws Exception {
        http
            // SPA-flavoured CSRF: token in a readable XSRF-TOKEN cookie, echoed back in X-XSRF-TOKEN.
            .csrf(c -> c.spa())
            .authorizeHttpRequests(a -> a
                // The live stream's later async dispatches reuse the request that was already checked.
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll()
                .requestMatchers("/api/auth/**", "/api/meta/**", "/actuator/health", "/actuator/health/liveness").permitAll()
                .requestMatchers("/api/**", "/actuator/**").authenticated()
                .anyRequest().permitAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                .accessDeniedHandler((req, res, ex) -> {
                    res.setStatus(403);
                    res.setContentType("application/json");
                    res.getWriter().write("{\"code\":\"forbidden\",\"message\":\"This request was blocked. Refresh the page and try again.\"}");
                }))
            .formLogin(f -> f.disable())
            .httpBasic(b -> b.disable())
            .logout(l -> l.disable())
            .requestCache(r -> r.disable())
            .headers(h -> h
                .contentSecurityPolicy(csp -> csp.policyDirectives(CSP))
                .frameOptions(f -> f.deny())
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                        "camera=(), microphone=(), geolocation=(), payment=(), usb=()"))
                .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Opener-Policy", "same-origin"))
                .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Resource-Policy", "same-origin")))
            .addFilterBefore(rateLimit, CsrfFilter.class);
        return http.build();
    }

    /** Registered inside the security chain above, so keep the servlet container from adding it twice. */
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitRegistration(RateLimitFilter f) {
        FilterRegistrationBean<RateLimitFilter> r = new FilterRegistrationBean<>(f);
        r.setEnabled(false);
        return r;
    }

    /** Argon2id for new hashes; the delegating encoder can still verify (and upgrade) older formats. */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("argon2", Map.of(
                "argon2", Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8(),
                "bcrypt", new BCryptPasswordEncoder(12)));
    }

    /** We authenticate in AuthService; this stops Spring Boot from creating a default in-memory user. */
    @Bean
    UserDetailsService noUserDetails() {
        return username -> { throw new UsernameNotFoundException("not used"); };
    }

    /** Session cookie: HttpOnly, SameSite=Lax, and in production Secure with the __Host- prefix. */
    @Bean
    CookieSerializer cookieSerializer(AppProperties props) {
        DefaultCookieSerializer s = new DefaultCookieSerializer();
        s.setCookieName(props.secureCookies() ? "__Host-splitmint" : "splitmint_session");
        s.setUseSecureCookie(props.secureCookies());
        s.setUseHttpOnlyCookie(true);
        s.setSameSite("Lax");
        s.setCookiePath("/");
        return s;
    }
}
