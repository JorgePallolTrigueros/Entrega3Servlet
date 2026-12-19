package es.agenda;

import es.agenda.Seguridad.Titular;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class Agenda {
    record Cuenta(String nombre, String apellidos, String correo) {}
    record Sesion(boolean temporal, Cuenta cuenta, String csrf) {}
    record Registro(@NotBlank @Size(max=60) String nombre, @Size(max=100) String apellidos,
                    @NotBlank @Email @Size(max=254) String correo, @Size(max=128) String clave,
                    @Size(max=128) String actual) {
        Registro {
            nombre = limpiar(nombre);
            apellidos = limpiar(apellidos);
            correo = limpiar(correo).toLowerCase(Locale.ROOT);
        }
        @Override public String toString() { return "Registro [privado]"; }
    }
    record Baja(@NotBlank @Size(max=128) String actual) {
        @Override public String toString() { return "Baja [privada]"; }
    }
    record Ficha(@NotBlank @Size(max=180) String linea, @Size(max=160) String complemento, boolean favorita) {
        Ficha {
            linea = limpiar(linea);
            complemento = limpiar(complemento);
        }
    }
    record Direccion(long id, String linea, String complemento, boolean favorita) {}

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final boolean temporal;

    Agenda(JdbcClient jdbc, PasswordEncoder encoder, Environment env) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.temporal = !env.matchesProfiles("mysql");
    }

    @GetMapping("/sesion")
    Sesion sesion(@AuthenticationPrincipal Titular titular, CsrfToken token) {
        Cuenta cuenta = titular == null ? null : jdbc.sql(
                "SELECT nombre, apellidos, correo FROM agenda_cuenta WHERE id = ?")
                .param(titular.id).query(Cuenta.class).optional().orElse(null);
        return new Sesion(temporal, cuenta, token.getToken());
    }

    @PostMapping("/registro")
    @ResponseStatus(CREATED)
    void registrar(@Valid @RequestBody Registro registro) {
        jdbc.sql("INSERT INTO agenda_cuenta (nombre, apellidos, correo, clave) VALUES (?, ?, ?, ?)")
                .params(registro.nombre(), registro.apellidos(), registro.correo(), codificar(registro.clave())).update();
    }

    @PutMapping("/cuenta")
    @ResponseStatus(NO_CONTENT)
    void cambiar(@AuthenticationPrincipal Titular t, @Valid @RequestBody Registro registro) {
        String hash = confirmar(t, registro.actual());
        if (registro.clave() != null && !registro.clave().isEmpty()) hash = codificar(registro.clave());
        comprobar(jdbc.sql("""
                UPDATE agenda_cuenta SET nombre=?, apellidos=?, correo=?, clave=?, revision=revision+1
                WHERE id=? AND revision=?
                """).params(registro.nombre(), registro.apellidos(), registro.correo(), hash, t.id, t.revision).update());
    }

    @DeleteMapping("/cuenta")
    @ResponseStatus(NO_CONTENT)
    void eliminar(@AuthenticationPrincipal Titular t, @Valid @RequestBody Baja baja) {
        confirmar(t, baja.actual());
        comprobar(jdbc.sql("DELETE FROM agenda_cuenta WHERE id=? AND revision=?").params(t.id, t.revision).update());
    }

    @GetMapping("/direcciones")
    List<Direccion> listar(@AuthenticationPrincipal Titular titular) {
        return jdbc.sql("SELECT id, linea, complemento, favorita FROM agenda_direccion WHERE cuenta_id=? ORDER BY id DESC")
                .param(titular.id).query(Direccion.class).list();
    }

    @PostMapping("/direcciones")
    @ResponseStatus(CREATED)
    Direccion crear(@AuthenticationPrincipal Titular t, @Valid @RequestBody Ficha ficha) {
        var claves = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO agenda_direccion (cuenta_id,linea,complemento,favorita) VALUES (?,?,?,?)")
                .params(t.id, ficha.linea(), ficha.complemento(), ficha.favorita()).update(claves, "id");
        return new Direccion(claves.getKey().longValue(), ficha.linea(), ficha.complemento(), ficha.favorita());
    }

    @PutMapping("/direcciones/{id}")
    Direccion actualizar(@AuthenticationPrincipal Titular t, @PathVariable long id, @Valid @RequestBody Ficha ficha) {
        comprobar(jdbc.sql("UPDATE agenda_direccion SET linea=?, complemento=?, favorita=? WHERE id=? AND cuenta_id=?")
                .params(ficha.linea(), ficha.complemento(), ficha.favorita(), id, t.id).update());
        return new Direccion(id, ficha.linea(), ficha.complemento(), ficha.favorita());
    }

    @DeleteMapping("/direcciones/{id}")
    @ResponseStatus(NO_CONTENT)
    void borrar(@AuthenticationPrincipal Titular t, @PathVariable long id) {
        comprobar(jdbc.sql("DELETE FROM agenda_direccion WHERE id=? AND cuenta_id=?").params(id, t.id).update());
    }

    private String confirmar(Titular t, String actual) {
        String guardada = jdbc.sql("SELECT clave FROM agenda_cuenta WHERE id=? AND revision=?")
                .params(t.id, t.revision).query(String.class).optional().orElse(null);
        if (actual == null || guardada == null || !encoder.matches(actual, guardada))
            throw new ResponseStatusException(BAD_REQUEST, "Comprueba la contraseña actual.");
        return guardada;
    }

    private String codificar(String clave) {
        if (clave == null || clave.isBlank() || clave.length() < 12)
            throw new ResponseStatusException(BAD_REQUEST, "La contraseña debe tener entre 12 y 128 caracteres.");
        return encoder.encode(clave);
    }

    private static String limpiar(String valor) { return valor == null ? "" : valor.strip(); }

    private static void comprobar(int filas) {
        if (filas == 0) throw new ResponseStatusException(NOT_FOUND, "No se encontró el registro.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> fallo(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("error", ex.getReason()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    ResponseEntity<?> invalido() {
        return ResponseEntity.badRequest().body(Map.of("error", "Comprueba los datos enviados."));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> conflicto() {
        return ResponseEntity.status(CONFLICT).body(Map.of("error", "No se puede utilizar ese correo."));
    }
}
