package es.agenda;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import static org.springframework.http.HttpMethod.*;
import static org.springframework.security.crypto.password.Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256;

@Configuration(proxyBeanMethods = false)
class Seguridad {
    static final class Titular extends User {
        final long id;
        final long revision;

        Titular(long id, long revision, String correo, String clave) {
            super(correo, clave, List.of(new SimpleGrantedAuthority("ROLE_TITULAR")));
            this.id = id;
            this.revision = revision;
        }
    }

    @Bean
    PasswordEncoder codificador() {
        return new Pbkdf2PasswordEncoder("", 16, 600_000, PBKDF2WithHmacSHA256);
    }

    @Bean
    UserDetailsService usuarios(JdbcClient jdbc) {
        return correo -> jdbc.sql("SELECT id, revision, correo, clave FROM agenda_cuenta WHERE correo = ?")
                .param(correo.strip().toLowerCase(Locale.ROOT))
                .query((rs, i) -> new Titular(rs.getLong("id"), rs.getLong("revision"),
                        rs.getString("correo"), rs.getString("clave")))
                .optional().orElseThrow(() -> new UsernameNotFoundException("Credenciales incorrectas"));
    }

    @Bean
    SecurityFilterChain reglas(HttpSecurity http, JdbcClient jdbc) throws Exception {
        http.requestCache(c -> c.disable())
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(
                        "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; "
                        + "connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")))
                .addFilterBefore(sesiones(jdbc), CsrfFilter.class)
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers(GET, "/", "/index.html", "/agenda.svg", "/agenda.css", "/agenda.js",
                                "/api/sesion").permitAll()
                        .requestMatchers(POST, "/api/registro").permitAll()
                        .requestMatchers(GET, "/api/direcciones").hasRole("TITULAR")
                        .requestMatchers(POST, "/api/direcciones").hasRole("TITULAR")
                        .requestMatchers(PUT, "/api/direcciones/{id}", "/api/cuenta").hasRole("TITULAR")
                        .requestMatchers(DELETE, "/api/direcciones/{id}", "/api/cuenta").hasRole("TITULAR")
                        .anyRequest().denyAll())
                .formLogin(l -> l.loginPage("/").loginProcessingUrl("/api/acceso")
                        .usernameParameter("correo").passwordParameter("clave")
                        .successHandler((req, res, auth) -> res.setStatus(204))
                        .failureHandler((req, res, ex) -> error(res, 401, "Correo o contraseña incorrectos.")))
                .logout(l -> l.logoutUrl("/api/salir").deleteCookies("AGENDASESSION")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> error(res, 401, "Vuelve a iniciar sesión."))
                        .accessDeniedHandler((req, res, ex) -> error(res, 403, "Recarga la página para continuar.")));
        return http.build();
    }

    // Al modificar o eliminar la cuenta caducan también las sesiones de otros dispositivos.
    private OncePerRequestFilter sesiones(JdbcClient jdbc) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.getPrincipal() instanceof Titular t && jdbc.sql(
                        "SELECT COUNT(*) FROM agenda_cuenta WHERE id = ? AND revision = ?")
                        .params(t.id, t.revision).query(Integer.class).single() == 0) {
                    new SecurityContextLogoutHandler().logout(req, res, auth);
                }
                chain.doFilter(req, res);
            }
        };
    }

    private static void error(HttpServletResponse res, int estado, String mensaje) throws IOException {
        res.setStatus(estado);
        res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write("{\"error\":\"" + mensaje + "\"}");
    }
}
