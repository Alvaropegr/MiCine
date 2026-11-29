/* MiCine para las Samsung de 2011-2014 (sistema «Orsay», como la UE40H5570).
   Es la app de Tizen tal cual (pantallas, catálogo, series, reproductor); aquí solo se cambia lo que en
   estas teles es distinto:
     - las teclas del mando tienen otros códigos y VOLVER cerraría la app si no se frena;
     - el vídeo lo pone el reproductor propio de la tele (SEF, o el antiguo si ese no está);
     - lo que se recuerda va a un archivo de la tele;
     - no hay teclado en pantalla: se entra con un código que se escribe en la web («Vincular una tele»).
   MC_SERVIDOR (js/servidor.js) lo escribe MiCine al instalar la app. Se carga después de reproductor.js
   y antes de app.js. */

var widgetAPI = null, pluginAPI = null, tvKey = null;
try { widgetAPI = new Common.API.Widget(); } catch (e) { /* no es una tele: se prueba en el navegador */ }
try { pluginAPI = new Common.API.Plugin(); } catch (e) { /* idem */ }
try { tvKey = new Common.API.TVKeyValue(); } catch (e) { /* idem */ }

var ES_ORSAY = !!widgetAPI;
if (typeof MC_SERVIDOR === 'undefined') var MC_SERVIDOR = location.protocol === 'http:' ? location.protocol + '//' + location.host : '';
MC.sinTeclado = true;

// ── Diagnóstico: lo que falle se cuenta a MiCine (solo se apunta con MICINE_DLNA_REGISTRO=1) ──

MC.diag = function (texto) {
  if (!MC_SERVIDOR) return;
  try {
    var x = new XMLHttpRequest();
    x.open('GET', MC_SERVIDOR + '/api/diag?m=' + encodeURIComponent(String(texto).slice(0, 500)), true);
    x.send(null);
  } catch (e) { /* sin red */ }
};

window.onerror = function (mensaje, archivo, linea) {
  MC.diag('error JS: ' + mensaje + ' (' + String(archivo || '').split('/').pop() + ':' + linea + ')');
};

// ── Mando ──────────────────────────────────────────────────────────────

function codigoTecla(nombre, defecto) {
  return tvKey && typeof tvKey[nombre] === 'number' ? tvKey[nombre] : defecto;
}

var TECLA_VOLVER = codigoTecla('KEY_RETURN', 88);

if (ES_ORSAY) {
  // En estas teles, 13 es el 8, 8 es el 4 y 27 es silencio: nada de los códigos del navegador.
  TECLAS = {};
  TECLAS[codigoTecla('KEY_LEFT', 4)] = 'izq';
  TECLAS[codigoTecla('KEY_RIGHT', 5)] = 'der';
  TECLAS[codigoTecla('KEY_UP', 29460)] = 'arr';
  TECLAS[codigoTecla('KEY_DOWN', 29461)] = 'aba';
  TECLAS[codigoTecla('KEY_ENTER', 29443)] = 'ok';
  TECLAS[TECLA_VOLVER] = 'atras';
  TECLAS[codigoTecla('KEY_PLAY', 71)] = 'play';
  TECLAS[codigoTecla('KEY_PAUSE', 74)] = 'pausa';
  TECLAS[codigoTecla('KEY_STOP', 70)] = 'stop';
  TECLAS[codigoTecla('KEY_FF', 72)] = 'avance';
  TECLAS[codigoTecla('KEY_RW', 69)] = 'retroceso';
  TECLAS[codigoTecla('KEY_INFO', 31)] = 'info';
  // CH+ y CH-: pasar páginas (lo mismo que AV PÁG y RE PÁG en un teclado).
  TECLAS[codigoTecla('KEY_CH_UP', 68)] = 'pagArr';
  TECLAS[codigoTecla('KEY_CH_DOWN', 65)] = 'pagAba';

  MC.tecla = function (e) {
    // Sin esto, VOLVER saca de la app.
    if (e.keyCode === TECLA_VOLVER && widgetAPI) {
      try { widgetAPI.blockNavigation(e); } catch (x) { /* versión sin esa función */ }
    }
    return TECLAS[e.keyCode] || null;
  };

  MC.escribiendo = function () { return false; };
}

MC.registrarTeclas = function () {
  if (!pluginAPI || !tvKey) return;
  // El volumen lo lleva la tele (con su aviso en pantalla), no la app.
  try {
    var nnavi = document.getElementById('pluginObjectNNavi');
    pluginAPI.SetBannerState(1);
    if (nnavi && nnavi.SetBannerState) nnavi.SetBannerState(2);
  } catch (e) { /* esta tele no lo necesita */ }
  var tele = ['KEY_VOL_UP', 'KEY_VOL_DOWN', 'KEY_MUTE'];
  for (var i = 0; i < tele.length; i++) {
    try { pluginAPI.unregistKey(tvKey[tele[i]]); } catch (e) { /* ya era de la tele */ }
  }
};

MC.cerrarApp = function () {
  if (widgetAPI) {
    try { return widgetAPI.sendReturnEvent(); } catch (e) { /* sigue abajo */ }
  }
  window.close();
};

// El foco tiene que estar siempre en el enlace para que lleguen las teclas.
function enfocarAncla() {
  var a = document.getElementById('ancla');
  if (a && document.activeElement !== a) {
    try { a.focus(); } catch (e) { /* aún no está */ }
  }
}

window.addEventListener('load', function () {
  enfocarAncla();
  setInterval(enfocarAncla, 1000);
  if (widgetAPI) {
    try { widgetAPI.sendReadyEvent(); } catch (e) { MC.diag('sendReadyEvent: ' + e); }
  }
  MC.diag('arrancada ' + window.innerWidth + 'x' + window.innerHeight + (ES_ORSAY ? '' : ' (navegador)'));
});

// ── Lo que se recuerda: un archivo de la tele (si no, lo de siempre) ──

(function () {
  var fs = null, carpeta = null, archivo, datos = {};
  try {
    fs = new FileSystem();
    carpeta = (window.curWidget && curWidget.id) || 'MiCine';
    if (!fs.isValidCommonPath(carpeta)) fs.createCommonDir(carpeta);
    archivo = carpeta + '/micine.json';
  } catch (e) {
    return; // no es una tele: localStorage (base.js)
  }
  try {
    var f = fs.openCommonFile(archivo, 'r');
    if (f) {
      datos = JSON.parse(f.readAll() || '{}') || {};
      fs.closeCommonFile(f);
    }
  } catch (e) { datos = {}; }

  MC.leer = function (clave, defecto) {
    return datos.hasOwnProperty(clave) ? datos[clave] : defecto;
  };
  MC.guardar = function (clave, valor) {
    if (valor === null) delete datos[clave];
    else datos[clave] = valor;
    try {
      var f = fs.openCommonFile(archivo, 'w');
      f.writeAll(JSON.stringify(datos));
      fs.closeCommonFile(f);
    } catch (e) { MC.diag('no se pudo guardar: ' + e); }
  };
})();

// ── Qué pone esta tele sin ayuda (2014: DivX/XviD sí; H.265 y 4K no) ──

CONTENEDORES_TELE = ['avi', 'divx', 'mkv', 'mp4', 'm4v', 'mov', 'ts', 'm2ts', 'mts', 'mpg', 'mpeg', 'vob', 'wmv', 'asf'];
VIDEO_TELE = ['h264', 'mpeg4', 'msmpeg4v3', 'msmpeg4v2', 'mpeg2video', 'mpeg1video', 'vc1', 'wmv3', 'h263'];
VIDEO_COPIA_TELE = ['h264', 'mpeg2video'];
MAX_ANCHO_TELE = 1920;
AUDIO_TELE = ['aac', 'ac3', 'eac3', 'mp3', 'mp2', 'pcm_s16le', 'pcm_s24le', 'wmav2', 'dts'];
// La tele mezcla ella misma el sonido de 5.1 a sus altavoces: no hace falta convertirlo.
AUDIO_TELE_MULTICANAL = ['ac3', 'eac3', 'aac', 'dts'];

// ── Reproductor de la tele ─────────────────────────────────────────────
// Mismas funciones que MotorAVPlay (motor.js); «hereda» de él para que el reproductor la trate como tele.

var motorOrsayActivo = null;
var sefAbierto = null; // el reproductor SEF se abre una sola vez (null = aún no se ha probado)

function abrirSef(sef) {
  if (sefAbierto !== null) return sefAbierto;
  sefAbierto = false;
  try {
    if (sef && sef.Open) {
      var r = sef.Open('Player', '1.000', 'Player');
      sefAbierto = r !== false && r !== 0 && r !== -1 && !!sef.Execute;
    }
  } catch (e) { MC.diag('SEF no disponible: ' + e); }
  return sefAbierto;
}

function MotorOrsay(contenedor) {
  this.contenedor = contenedor;
  this.ev = null;
  this.ms = 0;
  this.duracionMs = 0;
  this.estadoActual = 'NONE';
  this.audioActual = 0;
  this.sef = document.getElementById('pluginSef');
  this.viejo = document.getElementById('pluginPlayer');
  this.usaSef = abrirSef(this.sef);
  if (this.usaSef) {
    this.sef.OnEvent = function (tipo, dato) { if (motorOrsayActivo) motorOrsayActivo.eventoSef(tipo, dato); };
  } else if (this.viejo) {
    this.viejo.OnCurrentPlayTime = 'orsayTiempo';
    this.viejo.OnStreamInfoReady = 'orsayInfo';
    this.viejo.OnBufferingStart = 'orsayCargando';
    this.viejo.OnBufferingProgress = 'orsayProgreso';
    this.viejo.OnBufferingComplete = 'orsayCargado';
    this.viejo.OnRenderingComplete = 'orsayFin';
    this.viejo.OnConnectionFailed = 'orsayErrorRed';
    this.viejo.OnNetworkDisconnected = 'orsayErrorRed';
    this.viejo.OnStreamNotFound = 'orsayErrorRed';
    this.viejo.OnRenderError = 'orsayErrorFormato';
  }
  MC.diag('reproductor: ' + (this.usaSef ? 'SEF' : this.viejo ? 'INFOLINK' : 'ninguno'));
}

MotorOrsay.prototype = Object.create(MotorAVPlay.prototype);
MotorOrsay.prototype.constructor = MotorOrsay;

// Los del reproductor antiguo llaman a funciones globales por su nombre.
function orsayTiempo(ms) { if (motorOrsayActivo) motorOrsayActivo.alTiempo(ms); }
function orsayInfo() { if (motorOrsayActivo) motorOrsayActivo.alInfo(); }
function orsayCargando() { if (motorOrsayActivo && motorOrsayActivo.ev) motorOrsayActivo.ev.cargando(true, 0); }
function orsayProgreso(pct) { if (motorOrsayActivo && motorOrsayActivo.ev) motorOrsayActivo.ev.cargando(true, parseInt(pct, 10) || 0); }
function orsayCargado() { if (motorOrsayActivo && motorOrsayActivo.ev) motorOrsayActivo.ev.cargando(false); }
function orsayFin() { if (motorOrsayActivo && motorOrsayActivo.ev) motorOrsayActivo.ev.fin(); }
function orsayErrorRed() { if (motorOrsayActivo) motorOrsayActivo.alError('NETWORK'); }
function orsayErrorFormato(codigo) { if (motorOrsayActivo) motorOrsayActivo.alError('NOT_SUPPORTED ' + codigo); }

MotorOrsay.prototype.ejecutar = function () {
  try {
    if (this.usaSef) return this.sef.Execute.apply(this.sef, arguments);
    var nombre = arguments[0], args = Array.prototype.slice.call(arguments, 1);
    if (this.viejo && this.viejo[nombre]) return this.viejo[nombre].apply(this.viejo, args);
  } catch (e) {
    MC.diag('reproductor ' + arguments[0] + ': ' + e);
  }
  return -1;
};

// Códigos de evento del reproductor SEF.
MotorOrsay.prototype.eventoSef = function (tipo, dato) {
  tipo = parseInt(tipo, 10);
  if (tipo === 14) this.alTiempo(dato);                       // CURRENT_PLAYBACK_TIME
  else if (tipo === 9) this.alInfo();                         // STREAM_INFO_READY
  else if (tipo === 11) { if (this.ev) this.ev.cargando(true, 0); }              // BUFFERING_START
  else if (tipo === 13) { if (this.ev) this.ev.cargando(true, parseInt(dato, 10) || 0); } // BUFFERING_PROGRESS
  else if (tipo === 12) { if (this.ev) this.ev.cargando(false); }               // BUFFERING_COMPLETE
  else if (tipo === 8) { if (this.ev) this.ev.fin(); }        // RENDERING_COMPLETE
  else if (tipo === 1 || tipo === 2 || tipo === 3 || tipo === 4) this.alError('NETWORK ' + tipo);
  else if (tipo === 6) this.alError('NOT_SUPPORTED ' + dato); // RENDER_ERROR
};

MotorOrsay.prototype.alTiempo = function (ms) {
  this.ms = parseInt(ms, 10) || 0;
  if (this.estadoActual === 'READY') {
    this.estadoActual = 'PLAYING';
    if (this.ev) {
      this.ev.cargando(false);
      this.ev.listo();
    }
  }
  if (this.ev) this.ev.tiempo(this.ms / 1000);
};

MotorOrsay.prototype.alInfo = function () {
  var d = parseInt(this.ejecutar('GetDuration'), 10);
  if (d > 0) this.duracionMs = d;
};

MotorOrsay.prototype.alError = function (texto) {
  MC.diag('error del reproductor: ' + texto);
  if (this.estadoActual === 'NONE') return;
  this.estadoActual = 'NONE';
  if (this.ev) this.ev.error(textoError(texto));
};

MotorOrsay.prototype.abrir = function (url, inicio, ev) {
  this.cerrar();
  motorOrsayActivo = this;
  this.ev = ev;
  this.ms = Math.floor((inicio || 0) * 1000);
  this.duracionMs = 0;
  this.audioActual = 0;
  this.estadoActual = 'READY';
  MC.diag('abrir ' + url.replace(/\?.*$/, '') + ' desde ' + Math.round(inicio || 0) + ' s');
  ev.cargando(true, 0);
  var ancho = window.innerWidth || 960, alto = window.innerHeight || 540;
  if (this.usaSef) {
    this.ejecutar('InitPlayer', url);
    this.ejecutar('SetDisplayArea', 0, 0, ancho, alto);
    this.ejecutar('StartPlayback', Math.floor(inicio || 0));
  } else {
    this.ejecutar('SetDisplayArea', 0, 0, ancho, alto);
    if (inicio > 1) this.ejecutar('ResumePlay', url, Math.floor(inicio));
    else this.ejecutar('Play', url);
  }
};

MotorOrsay.prototype.estado = function () { return this.estadoActual; };

MotorOrsay.prototype.play = function () {
  if (this.estadoActual !== 'PAUSED') return;
  this.ejecutar('Resume');
  this.estadoActual = 'PLAYING';
};

MotorOrsay.prototype.pausa = function () {
  if (this.estadoActual !== 'PLAYING') return;
  this.ejecutar('Pause');
  this.estadoActual = 'PAUSED';
};

MotorOrsay.prototype.enPausa = function () { return this.estadoActual !== 'PLAYING'; };

/** Estas teles solo saltan hacia delante o hacia atrás un número de segundos. */
MotorOrsay.prototype.ir = function (segundos) {
  var destino = Math.max(0, Math.min(segundos, this.duracion() ? this.duracion() - 1 : segundos));
  var paso = Math.round(destino - this.tiempo());
  if (!paso) return;
  this.ejecutar(paso > 0 ? 'JumpForward' : 'JumpBackward', Math.abs(paso));
  this.ms = Math.floor(destino * 1000);
};

MotorOrsay.prototype.tiempo = function () { return this.ms / 1000; };

MotorOrsay.prototype.duracion = function () {
  if (!this.duracionMs && this.estadoActual !== 'NONE') this.alInfo();
  return this.duracionMs / 1000;
};

MotorOrsay.prototype.audios = function () {
  var n = this.usaSef ? parseInt(this.ejecutar('GetTotalNumOfStreamID', 1), 10) : 0;
  if (!(n > 1)) return [{ id: 0, idioma: '', nombre: 'Predeterminado', detalle: '', activa: true }];
  var lista = [];
  for (var i = 0; i < n; i++) lista.push({ id: i, idioma: '', nombre: 'Pista ' + (i + 1), detalle: '', activa: i === this.audioActual });
  return lista;
};

MotorOrsay.prototype.elegirAudio = function (id) {
  if (!this.usaSef) return;
  this.ejecutar('SetStreamID', 1, id);
  this.audioActual = id;
};

MotorOrsay.prototype.textos = function () { return []; };
MotorOrsay.prototype.elegirTexto = function () {};

MotorOrsay.prototype.cerrar = function () {
  if (this.estadoActual !== 'NONE') this.ejecutar('Stop');
  this.estadoActual = 'NONE';
  this.ms = 0;
  this.duracionMs = 0;
};

if (ES_ORSAY) {
  MC.crearMotor = function (contenedor) { return new MotorOrsay(contenedor); };
}

// ── Entrar con un código (no hay teclado en pantalla) ──────────────────

function PantallaVincular(mensaje) {
  this.mensaje = mensaje || '';
  this.secreto = null;
  this.fuera = false;
  this.codigo = MC.h('div', { class: 'vincular-codigo' }, '· · ·');
  this.estado = MC.h('p', { class: 'vincular-estado' }, 'Pidiendo un código a MiCine…');
  var web = MC_SERVIDOR.replace(/^https?:\/\//, '');
  this.el = MC.h('div', { class: 'pantalla vincular' },
    MC.h('div', { class: 'menu' }, logo()),
    MC.h('div', { class: 'vincular-caja' },
      this.mensaje ? MC.h('p', { class: 'vincular-aviso' }, this.mensaje) : null,
      MC.h('h1', null, 'Entra con tu usuario'),
      MC.h('p', null, 'En el móvil o el ordenador, abre MiCine (', MC.h('strong', null, web), '), pulsa tu nombre arriba a la derecha y, en ',
        MC.h('strong', null, 'Vincular una tele'), ', escribe este código:'),
      this.codigo,
      this.estado));
}

PantallaVincular.prototype.entrarPantalla = function () {
  this.fuera = false;
  MC.api.servidor = MC_SERVIDOR;
  MC.api.token = '';
  this.pedir();
};

PantallaVincular.prototype.salirPantalla = function () {
  this.fuera = true;
  clearTimeout(this.t);
};

PantallaVincular.prototype.pedir = function () {
  var yo = this;
  this.fallo = false;
  clearTimeout(this.t);
  if (!MC_SERVIDOR) {
    this.fallo = true;
    this.estado.textContent = 'Esta app no sabe dónde está MiCine: vuelve a instalarla desde el ordenador.';
    return;
  }
  MC.api.pedir('POST', '/api/vincular/pedir', {}, function (r) {
    if (yo.fuera) return;
    yo.secreto = r.secreto;
    yo.codigo.textContent = String(r.codigo).replace(/^(\d{3})(\d{3})$/, '$1 $2');
    yo.estado.textContent = 'Esperando… (el código vale 10 minutos; si caduca, sale otro)';
    yo.preguntar();
  }, function (e) {
    if (yo.fuera) return;
    yo.fallo = true;
    yo.codigo.textContent = '· · ·';
    yo.estado.textContent = e.mensaje + ' Pulsa OK para volver a intentarlo.';
  });
};

PantallaVincular.prototype.preguntar = function () {
  var yo = this;
  this.t = setTimeout(function () {
    if (yo.fuera) return;
    MC.api.pedir('POST', '/api/vincular/estado', { secreto: yo.secreto }, function (r) {
      if (yo.fuera) return;
      if (!r.token) return yo.preguntar();
      MC.api.token = r.token;
      MC.guardar('sesion', { servidor: MC_SERVIDOR, usuario: r.usuario.nombre, token: r.token });
      MC.irInicio();
    }, function (e) {
      if (yo.fuera) return;
      if (e.codigo === 404) yo.pedir(); // caducado: otro código
      else yo.preguntar();               // sin red un momento: se sigue preguntando
    });
  }, 2500);
};

PantallaVincular.prototype.tecla = function (t) {
  if (t === 'ok' && this.fallo) this.pedir();
  else if (t === 'atras') MC.preguntarSalir();
};

PantallaConectar = PantallaVincular;
