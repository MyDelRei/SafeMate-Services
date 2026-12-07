package com.aub.smd.auth.config;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import com.aub.smd.auth.domain.BoRole;
import com.aub.smd.auth.domain.ClientInfo;
import com.aub.smd.auth.service.AuthSession;
import com.aub.smd.auth.service.BoAuthService;
import com.aub.smd.auth.web.ActivityFilter;

/**
 * Back office security: form login, ADMIN only, CSRF on, sessions in Postgres (Spring Session JDBC),
 * idle timeout {@code spring.session.timeout} (5 min).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(AuthProperties.class)
class SecurityConfig {

    /** Session cookie name used by Spring Session. */
    static final String SESSION_COOKIE = "SESSION";

    /**
     * One-way BCrypt (cost 12). The {bcrypt} prefix lets us move to a stronger algorithm later
     * without resetting existing passwords.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("bcrypt", Map.of("bcrypt", new BCryptPasswordEncoder(12)));
    }

    /**
     * Session cookie flags set here explicitly (not copied from the servlet container):
     * HttpOnly (no JS access), SameSite=Lax, Secure when SMD_COOKIE_SECURE=true (HTTPS).
     * No Max-Age: the cookie ends with the browser; the 5 min idle timeout is enforced server-side.
     */
    @Bean
    CookieSerializer cookieSerializer(@Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        DefaultCookieSerializer cookie = new DefaultCookieSerializer();
        cookie.setCookieName(SESSION_COOKIE);
        cookie.setCookiePath("/");
        cookie.setUseHttpOnlyCookie(true);
        cookie.setSameSite("Lax");
        cookie.setUseSecureCookie(secure);
        return cookie;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, BoAuthService auth) throws Exception {
        http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/login", "/error").permitAll()
                        .anyRequest().hasRole(BoRole.ADMIN.name()))
                .formLogin(f -> f
                        .loginPage("/login")
                        .successHandler(new LoginSuccessHandler(auth))
                        .failureHandler(new LoginFailureHandler(auth))
                        .permitAll())
                .logout(l -> l
                        .logoutUrl("/logout")
                        .addLogoutHandler(new AuditLogoutHandler(auth))
                        .logoutSuccessUrl("/login?logout")
                        .deleteCookies(SESSION_COOKIE))
                // Request with a session cookie that no longer exists (idle timeout) → explain on the login page.
                .sessionManagement(s -> s.invalidSessionUrl("/login?expired"))
                .addFilterAfter(new ActivityFilter(auth), AuthorizationFilter.class);
        return http.build();
    }

    /** Starts the bo_session row, keeps its id in the HTTP session, then goes to the saved page or the dashboard. */
    static final class LoginSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

        private final BoAuthService auth;

        LoginSuccessHandler(BoAuthService auth) {
            this.auth = auth;
            setDefaultTargetUrl("/dashboard");
        }

        @Override
        public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                            Authentication authentication) throws ServletException, IOException {
            BoAuthService.LoginResult login = auth.loginSucceeded(authentication.getName(), ClientInfo.of(request));
            HttpSession session = request.getSession();
            session.setAttribute(AuthSession.SESSION_ID, login.sessionId());
            session.setAttribute(AuthSession.USER_ID, login.userId());
            super.onAuthenticationSuccess(request, response, authentication);
        }
    }

    /** Records the failure (and lockout); the page shows one generic message whatever the reason. */
    static final class LoginFailureHandler implements AuthenticationFailureHandler {

        private final BoAuthService auth;

        LoginFailureHandler(BoAuthService auth) {
            this.auth = auth;
        }

        @Override
        public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                            AuthenticationException exception) throws IOException {
            auth.loginFailed(request.getParameter("username"), reason(exception), ClientInfo.of(request));
            response.sendRedirect(request.getContextPath() + "/login?error");
        }

        static String reason(AuthenticationException e) {
            if (e instanceof BadCredentialsException) {
                return "BAD_CREDENTIALS";
            }
            if (e instanceof LockedException) {
                return "LOCKED";
            }
            if (e instanceof DisabledException) {
                return "DISABLED";
            }
            return e.getClass().getSimpleName();
        }
    }

    /** Ends the bo_session row (LOGOUT) before Spring Security invalidates the HTTP session. */
    static final class AuditLogoutHandler implements LogoutHandler {

        private final BoAuthService auth;

        AuditLogoutHandler(BoAuthService auth) {
            this.auth = auth;
        }

        @Override
        public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
            HttpSession session = request.getSession(false);
            if (session == null) {
                return;
            }
            UUID sessionId = (UUID) session.getAttribute(AuthSession.SESSION_ID);
            Long userId = (Long) session.getAttribute(AuthSession.USER_ID);
            if (sessionId != null && userId != null) {
                auth.loggedOut(sessionId, userId, ClientInfo.of(request));
            }
        }
    }
}
