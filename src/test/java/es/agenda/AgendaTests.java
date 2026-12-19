package es.agenda;

import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@Transactional
class AgendaTests {
    private static final String FICHA = """
            {"linea":"Calle del Faro, 12","complemento":"Puerto","favorita":true}
            """;
    private final String clave = UUID.randomUUID().toString();
    private final String correo = "luz@example.invalid";
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    private MockMvc web;

    @BeforeEach
    void preparar(@Autowired WebApplicationContext contexto) {
        web = MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build();
    }

    @Test
    void recursosPublicosYBaseTemporal(@Autowired DataSource datos) throws Exception {
        try (var conexion = datos.getConnection()) {
            assertTrue(conexion.getMetaData().getURL().startsWith("jdbc:h2:mem:"));
        }
        web.perform(get("/")).andExpect(status().isOk());
        web.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Mis direcciones")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")));
        for (String ruta : new String[]{"/agenda.css","/agenda.svg","/agenda.js"}) {
            web.perform(get(ruta)).andExpect(status().isOk());
        }
        for (String ruta : new String[]{"/agenda.sql", "/api/direcciones", "/CrudUser.jsp", "/direccion?action=delete"}) {
            web.perform(get(ruta)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void csrfRegistroYAcceso() throws Exception {
        for (String ruta : new String[]{"acceso","registro","salir","direcciones"}) {
            web.perform(post("/api/" + ruta)).andExpect(status().isForbidden());
        }
        var s = new MockHttpSession();
        String token = token(s);
        crear(correo, clave).andExpect(status().isCreated());
        String id = s.getId();
        web.perform(post("/api/acceso").session(s).param("correo", correo).param("clave", clave)
                        .header("X-CSRF-TOKEN", token).with(r -> { r.setRequestedSessionId(id); return r; }))
                .andExpect(status().isNoContent());
        assertNotEquals(id, s.getId());
        web.perform(post("/api/salir").session(s).header("X-CSRF-TOKEN", token))
                .andExpect(status().isForbidden());
        web.perform(post("/api/salir").session(s).header("X-CSRF-TOKEN", token(s)))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("AGENDASESSION", 0));
        assertTrue(s.isInvalid());
    }

    @Test
    void validaDatosYProtegeCredenciales(@Autowired PasswordEncoder codificador) throws Exception {
        crear(correo, "x").andExpect(status().isBadRequest());
        crear("correo-invalido", clave).andExpect(status().isBadRequest());
        crear(correo, clave).andExpect(status().isCreated());
        crear(correo.toUpperCase(), UUID.randomUUID().toString()).andExpect(status().isConflict());
        String hash = jdbc.sql("SELECT clave FROM agenda_cuenta").query(String.class).single();
        assertTrue(codificador.matches(clave, hash));
        acceso(correo, UUID.randomUUID().toString(), new MockHttpSession()).andExpect(status().isUnauthorized());
        var s = entrar(correo, clave);
        web.perform(get("/api/sesion").session(s))
                .andExpect(content().string(not(containsString("clave"))))
                .andExpect(content().string(not(containsString("revision"))));
        enviar(s, post("/api/direcciones"), "{\"linea\":\"  \"}").andExpect(status().isBadRequest());
        enviar(s, post("/api/direcciones"), "{\"linea\":\"Calle\",\"cuentaId\":123}").andExpect(status().isBadRequest());
    }

    @Test
    void soloElTitularPuedeLeerModificarYEliminar() throws Exception {
        var a = alta(correo);
        var b = alta("rio@example.invalid");
        long id = nueva(a);
        String ruta = "/api/direcciones/" + id;
        web.perform(get("/api/direcciones").session(b)).andExpect(content().string("[]"));
        enviar(b, put(ruta), FICHA).andExpect(status().isNotFound());
        enviar(b, delete(ruta), "").andExpect(status().isNotFound());
        web.perform(get("/api/direcciones").session(a)).andExpect(content().string(containsString("Puerto")));
        enviar(a, put(ruta), FICHA.replace("Puerto", "Plaza")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Plaza")));
        enviar(a, delete(ruta), "").andExpect(status().isNoContent());
        web.perform(get("/api/direcciones").session(a)).andExpect(content().string("[]"));
    }

    @Test
    void cambiarCuentaExigeLaClaveActualYRevocaSesiones() throws Exception {
        var a = alta(correo);
        var b = entrar(correo, clave);
        nueva(a);
        var nueva = UUID.randomUUID().toString();
        String nuevoCorreo = "sol@example.invalid";
        String cambio = json.writeValueAsString(Map.of("nombre","Sol","correo",nuevoCorreo,"actual",clave,"clave",nueva));
        enviar(a, put("/api/cuenta"), cambio.replace(clave, "x")).andExpect(status().isBadRequest());
        enviar(a, put("/api/cuenta"), cambio).andExpect(status().isNoContent());
        for (var s : new MockHttpSession[]{a, b}) {
            web.perform(get("/api/direcciones").session(s)).andExpect(status().isUnauthorized());
        }
        var sesion = entrar(nuevoCorreo, nueva);
        web.perform(get("/api/direcciones").session(sesion)).andExpect(content().string(containsString("Puerto")));
    }

    @Test
    void bajaSoloBorraLasDireccionesDeSuCuenta() throws Exception {
        var a = alta(correo);
        var b = alta("rio@example.invalid");
        nueva(a);
        nueva(b);
        enviar(a, delete("/api/cuenta"), "{\"actual\":\"x\"}").andExpect(status().isBadRequest());
        enviar(a, delete("/api/cuenta"), json.writeValueAsString(Map.of("actual", clave)))
                .andExpect(status().isNoContent());
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM agenda_direccion").query(Integer.class).single());
        web.perform(get("/api/direcciones").session(b)).andExpect(content().string(containsString("Puerto")));
        web.perform(get("/api/direcciones").session(a)).andExpect(status().isUnauthorized());
    }

    private String token(MockHttpSession s) throws Exception {
        var r = web.perform(get("/api/sesion").session(s)).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(r.getContentAsByteArray()).get("csrf").asString();
    }

    private ResultActions enviar(MockHttpSession s, MockHttpServletRequestBuilder req, String datos) throws Exception {
        return web.perform(req.session(s).header("X-CSRF-TOKEN", token(s)).contentType(APPLICATION_JSON).content(datos));
    }

    private ResultActions crear(String email, String password) throws Exception {
        return enviar(new MockHttpSession(), post("/api/registro"),
                json.writeValueAsString(Map.of("nombre", "Luz", "correo", email, "clave", password)));
    }

    private ResultActions acceso(String email, String password, MockHttpSession s) throws Exception {
        return web.perform(post("/api/acceso").session(s).param("correo", email).param("clave", password)
                .header("X-CSRF-TOKEN", token(s)));
    }

    private MockHttpSession entrar(String email, String password) throws Exception {
        var s = new MockHttpSession();
        acceso(email, password, s).andExpect(status().isNoContent());
        return s;
    }

    private MockHttpSession alta(String email) throws Exception {
        crear(email, clave).andExpect(status().isCreated());
        return entrar(email, clave);
    }

    private long nueva(MockHttpSession s) throws Exception {
        var r = enviar(s, post("/api/direcciones"), FICHA).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(r.getContentAsByteArray()).get("id").asLong();
    }
}
