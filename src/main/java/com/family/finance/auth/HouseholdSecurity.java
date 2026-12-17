package com.family.finance.auth;

import com.family.finance.service.member.MemberDirectory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;

@Configuration
public class HouseholdSecurity {
    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    UserDetailsService userDetailsService(MemberDirectory directory) {
        return username -> {
            var member = directory.signedMember(username);
            if (member == null) throw new UsernameNotFoundException("账号或密码有误");
            return new MemberPrincipal(member);
        };
    }

    @Bean
    @DependsOnDatabaseInitialization
    SecurityFilterChain householdChain(HttpSecurity http, MemberDirectory directory, LedgerWriteGate gate,
                                       JdbcTemplate jdbc, UserDetailsService users) throws Exception {
        var denied = new AccessDeniedHandlerImpl();
        String key = jdbc.queryForObject("SELECT signing_key FROM local_login_key WHERE id=1", String.class);
        var remember = new TokenBasedRememberMeServices(key, users) {
            @Override
            public void onLoginSuccess(HttpServletRequest request, HttpServletResponse response,
                                       org.springframework.security.core.Authentication authentication) {
                if (authentication.getPrincipal() instanceof MemberPrincipal principal && !principal.isMustChangePw()) {
                    super.onLoginSuccess(request, response, authentication);
                }
            }
        };
        remember.setAlwaysRemember(true);
        remember.setCookieName("HOUSEHOLD_LEDGER_REMEMBER");
        remember.setTokenValiditySeconds((int) Duration.ofDays(30).toSeconds());
        return http.authorizeHttpRequests(routes -> routes
                        .requestMatchers("/login", "/setup", "/setup/**", "/css/**", "/js/**", "/vendor/**", "/health", "/error").permitAll()
                        .requestMatchers("/settings/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/overview", true).permitAll())
                .rememberMe(config -> config.key(key).rememberMeServices(remember))
                .logout(logout -> logout.logoutSuccessUrl("/login"))
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, failure) -> {
                    if (failure instanceof CsrfException && "POST".equals(request.getMethod())
                            && Set.of("/login", "/setup").contains(request.getServletPath())) {
                        response.sendRedirect(request.getContextPath() + request.getServletPath() + "?stale=1");
                        return;
                    }
                    denied.handle(request, response, failure);
                }))
                .addFilterAfter(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                            throws ServletException, IOException {
                        boolean writing = !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod());
                        if (writing) gate.lock();
                        else gate.readLock();
                        try {
                            var auth = SecurityContextHolder.getContext().getAuthentication();
                            if (auth != null && auth.getPrincipal() instanceof MemberPrincipal principal
                                    && !directory.sessionValid(principal.getMemberId(), principal.getUsername(),
                                    principal.getPassword(), principal.getRoleLabel())) {
                                SecurityContextHolder.clearContext();
                                if (req.getSession(false) != null) req.getSession(false).invalidate();
                                res.sendRedirect(req.getContextPath() + "/login");
                                return;
                            }
                            if (auth != null && auth.getPrincipal() instanceof MemberPrincipal principal
                                    && principal.isMustChangePw()
                                    && !Set.of("/profile/password","/logout","/error").contains(req.getServletPath())
                                    && !req.getServletPath().startsWith("/css/") && !req.getServletPath().startsWith("/js/")
                                    && !req.getServletPath().startsWith("/vendor/")) {
                                res.sendRedirect(req.getContextPath() + "/profile/password");
                                return;
                            }
                            chain.doFilter(req, res);
                        } finally {
                            if (writing) gate.unlock();
                            else gate.readUnlock();
                        }
                    }
                }, RememberMeAuthenticationFilter.class)
                .build();
    }
}
