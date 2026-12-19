'use strict';

const $ = id => document.getElementById(id);
const demo = globalThis.AGENDA_DEMO;
const entrada = $('entrar'), formulario = $('direccion'), perfil = $('cambiar'), eliminar = $('eliminar');
let cuenta, csrf, elegida, direcciones = [], favoritas = false;
const limpiar = texto => texto.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '');
const campos = form => Object.fromEntries(new FormData(form));
const aviso = mensaje => $('mensaje').textContent = mensaje;
const error = (form, mensaje) => form.querySelector('.error').textContent = mensaje;

async function api(ruta, metodo = 'GET', datos) {
  const headers = {};
  if (metodo !== 'GET') headers['X-CSRF-TOKEN'] = csrf;
  const acceso = datos instanceof URLSearchParams;
  if (datos && !acceso) headers['Content-Type'] = 'application/json';
  const respuesta = await fetch('/api/' + ruta, {
    method: metodo, headers, body: acceso ? datos : JSON.stringify(datos), cache: 'no-store'
  });
  const cuerpo = await respuesta.json().catch(() => null);
  if (!respuesta.ok) {
    if ((respuesta.status === 401 && ruta !== 'acceso') || respuesta.status === 403) {
      document.querySelectorAll('dialog[open]').forEach(d => d.close());
      await iniciar();
    }
    throw new Error(cuerpo?.error || 'No se pudo completar la operación.');
  }
  return cuerpo;
}

async function iniciar() {
  const sesion = demo ? { cuenta: demo } : await api('sesion');
  csrf = sesion.csrf;
  cuenta = sesion.cuenta;
  $('volver').hidden = $('muestra').hidden = !demo;
  $('acciones').hidden = !cuenta || !!demo;
  $('agenda').hidden = !cuenta;
  $('acceso').hidden = !!cuenta;
  $('temporal').hidden = !sesion.temporal;
  $('titular').textContent = cuenta ? 'Agenda de ' + cuenta.nombre : '';
  direcciones = cuenta ? (demo ? structuredClone(demo.direcciones) : await api('direcciones')) : [];
  aviso('');
  filtrar(false, true);
}

function filtrar(soloFavoritas, limpiarBusqueda = false) {
  favoritas = soloFavoritas;
  if (limpiarBusqueda) $('buscar').value = '';
  $('todas').setAttribute('aria-pressed', String(!favoritas));
  $('favoritas').setAttribute('aria-pressed', String(favoritas));
  dibujar();
}

function dibujar() {
  const q = limpiar($('buscar').value.trim());
  const visibles = direcciones.filter(d => (!favoritas || d.favorita) &&
      limpiar(d.linea + ' ' + (d.complemento || '')).includes(q));
  $('cuenta').textContent = visibles.length === 1 ? '1 dirección' : visibles.length + ' direcciones';
  $('tarjetas').replaceChildren();
  $('vacio').hidden = visibles.length > 0;
  $('sinResultados').textContent = direcciones.length ? 'Sin coincidencias' : 'Tu agenda está vacía';
  $('restablecer').textContent = direcciones.length ? 'Ver todas las direcciones' : 'Añadir la primera dirección';
  visibles.forEach((d, i) => {
    const tarjeta = $('ficha').content.firstElementChild.cloneNode(true);
    tarjeta.querySelector('.numero').textContent = 'N.º ' + String(i + 1).padStart(2, '0');
    tarjeta.querySelector('h2').textContent = d.linea;
    tarjeta.querySelector('p').textContent = d.complemento || '';
    const estrella = tarjeta.querySelector('.estrella');
    estrella.textContent = d.favorita ? '★' : '☆';
    estrella.setAttribute('aria-pressed', String(d.favorita));
    estrella.setAttribute('aria-label', 'Favorita, ' + d.linea);
    estrella.addEventListener('click', () => ejecutar(estrella, async () => {
      await guardar(d, { linea: d.linea, complemento: d.complemento, favorita: !d.favorita });
      $('tarjetas').children[i]?.querySelector('.estrella').focus();
    }));
    tarjeta.querySelector('[data-accion=editar]').onclick = () => editar(d);
    tarjeta.querySelector('[data-accion=borrar]').onclick = () => confirmar(d);
    $('tarjetas').append(tarjeta);
  });
}

async function ejecutar(boton, tarea) {
  if (boton.disabled) return;
  boton.disabled = true;
  aviso('');
  try { await tarea(); }
  catch (e) {
    const mensaje = e instanceof TypeError ? 'No se pudo conectar. Inténtalo de nuevo.' : e.message;
    if (boton.closest('dialog[open]') || boton.form === entrada) error(boton.form, mensaje);
    else aviso(mensaje);
  } finally { boton.disabled = false; }
}

function alEnviar(form, tarea) {
  form.addEventListener('submit', evento => {
    evento.preventDefault();
    error(form, '');
    ejecutar(evento.submitter || form.querySelector('.principal'), () => tarea(campos(form)));
  });
}

function modoRegistro(registro) {
  entrada.reset();
  error(entrada, '');
  $('alta').hidden = $('alta').disabled = !registro;
  $('tituloAcceso').textContent = registro ? 'Crear cuenta' : 'Iniciar sesión';
  $('enviar').textContent = registro ? 'Crear cuenta' : 'Entrar';
  $('alternar').textContent = registro ? 'Ya tengo cuenta' : 'Crear cuenta';
  entrada.elements.clave.autocomplete = registro ? 'new-password' : 'current-password';
}

$('alternar').onclick = () => modoRegistro($('alta').hidden);
alEnviar(entrada, async datos => {
  if (!$('alta').hidden) await api('registro', 'POST', datos);
  await api('acceso', 'POST', new URLSearchParams({ correo: datos.correo, clave: datos.clave }));
  modoRegistro(false);
  await iniciar();
});
$('salir').onclick = () => ejecutar($('salir'), async () => {
  await api('salir', 'POST');
  await iniciar();
});

function editar(d) {
  elegida = d;
  formulario.reset();
  error(formulario, '');
  $('tituloDireccion').textContent = d ? 'Editar dirección' : 'Nueva dirección';
  $('instrucciones').textContent = demo ? 'Demo local. Escribe solo datos ficticios.' : 'Solo tú podrás ver esta dirección.';
  formulario.elements.linea.value = d?.linea || '';
  formulario.elements.complemento.value = d?.complemento || '';
  formulario.elements.favorita.checked = !!d?.favorita;
  $('editor').showModal();
}

async function guardar(d, datos) {
  const nueva = demo ? { id: d?.id ?? Math.max(0, ...direcciones.map(x => x.id)) + 1, ...datos }
      : await api(d ? 'direcciones/' + d.id : 'direcciones', d ? 'PUT' : 'POST', datos);
  if (d) direcciones = direcciones.map(x => x.id === d.id ? nueva : x);
  else direcciones.unshift(nueva);
  dibujar();
}

alEnviar(formulario, async datos => {
  datos.linea = datos.linea.trim();
  if (!datos.linea) throw new Error('Escribe una dirección.');
  datos.complemento = datos.complemento.trim();
  datos.favorita = formulario.elements.favorita.checked;
  await guardar(elegida, datos);
  filtrar(false, true);
  $('editor').close();
});
$('nueva').onclick = () => editar(null);
$('restablecer').onclick = () => direcciones.length ? filtrar(false, true) : editar(null);
$('todas').onclick = () => filtrar(false);
$('favoritas').onclick = () => filtrar(true);
$('buscar').oninput = dibujar;

$('perfil').onclick = () => {
  perfil.reset();
  error(perfil, '');
  for (const campo of ['nombre', 'apellidos', 'correo']) perfil.elements[campo].value = cuenta[campo] || '';
  $('datosCuenta').showModal();
};
alEnviar(perfil, async datos => {
  await api('cuenta', 'PUT', datos);
  $('datosCuenta').close();
  await iniciar();
  aviso('Datos actualizados. Vuelve a iniciar sesión.');
});
$('baja').onclick = () => {
  $('datosCuenta').close();
  confirmar(null);
};

function confirmar(d) {
  elegida = d;
  error(eliminar, '');
  $('tituloBorrar').textContent = d ? '¿Eliminar dirección?' : '¿Eliminar mi cuenta?';
  $('detalleBorrar').textContent = d ? d.linea : 'Se eliminarán de forma permanente tu cuenta y todas tus direcciones.';
  $('validarBaja').hidden = eliminar.elements.actual.disabled = !!d;
  $('confirmacion').showModal();
}
alEnviar(eliminar, async datos => {
  if (elegida) {
    if (!demo) await api('direcciones/' + elegida.id, 'DELETE');
    direcciones = direcciones.filter(d => d.id !== elegida.id);
    dibujar();
  } else {
    await api('cuenta', 'DELETE', datos);
    await iniciar();
    aviso('Se ha eliminado tu cuenta.');
  }
  $('confirmacion').close();
});

document.querySelectorAll('[data-cerrar]').forEach(b => b.onclick = () => b.closest('dialog').close());
document.querySelectorAll('dialog').forEach(d => d.addEventListener('close', () => d.querySelector('form').reset()));
iniciar().catch(() => aviso('No se pudo abrir la agenda. Recarga la página para volver a intentarlo.'));
