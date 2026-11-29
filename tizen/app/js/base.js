/* MiCine para teles Samsung (Tizen).
   Todo está escrito en JavaScript «antiguo» (ES5, sin librerías) a propósito: así funciona
   también en los navegadores de las teles de 2015-2017, que no entienden el moderno. */

var MC = {};

// ── DOM ────────────────────────────────────────────────────────────────

MC.h = function (etiqueta, atributos) {
  var el = document.createElement(etiqueta);
  for (var k in atributos || {}) {
    var v = atributos[k];
    if (!atributos.hasOwnProperty(k) || v === null || v === undefined || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k.indexOf('on') === 0) el.addEventListener(k.slice(2), v);
    else el.setAttribute(k, v);
  }
  for (var i = 2; i < arguments.length; i++) MC.anadir(el, arguments[i]);
  return el;
};

MC.anadir = function (el, hijo) {
  if (hijo === null || hijo === undefined || hijo === false) return;
  if (hijo instanceof Array) {
    for (var i = 0; i < hijo.length; i++) MC.anadir(el, hijo[i]);
  } else {
    el.appendChild(typeof hijo === 'object' ? hijo : document.createTextNode(String(hijo)));
  }
};

MC.vaciar = function (el) {
  while (el.firstChild) el.removeChild(el.firstChild);
};

MC.clase = function (el, nombre, activa) {
  var clases = (' ' + el.className + ' ').replace(' ' + nombre + ' ', ' ');
  el.className = (activa ? clases + nombre : clases).replace(/^\s+|\s+$/g, '').replace(/\s+/g, ' ');
};

MC.mover = function (el, x, y) {
  var t = 'translate(' + (x || 0) + 'px,' + (y || 0) + 'px)';
  el.style.webkitTransform = t;
  el.style.transform = t;
};

var ICONOS = {
  play: [['path', { d: 'M14 7 L41 24 L14 41 Z' }]],
  pausa: [['path', { d: 'M11 7h9v34h-9z M28 7h9v34h-9z' }]],
  atras10: [
    ['path', { d: 'M24 10 A15 15 0 1 1 9 25', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M24 3 L15 10 L24 17 Z' }],
    ['text', { x: 24, y: 30, 'font-size': 13, 'font-weight': 'bold', 'text-anchor': 'middle', 'font-family': 'Arial' }, '10']
  ],
  adelante10: [
    ['path', { d: 'M24 10 A15 15 0 1 0 39 25', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M24 3 L33 10 L24 17 Z' }],
    ['text', { x: 24, y: 30, 'font-size': 13, 'font-weight': 'bold', 'text-anchor': 'middle', 'font-family': 'Arial' }, '10']
  ],
  subtitulos: [
    ['rect', { x: 4, y: 9, width: 40, height: 30, rx: 5, fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M11 19h17v4H11z M31 19h6v4h-6z M11 27h9v4h-9z M23 27h14v4H23z' }]
  ],
  reinicio: [['path', { d: 'M9 8h5v32H9z M40 8 L17 24 L40 40 Z' }]],
  lupa: [
    ['circle', { cx: 20, cy: 20, r: 12, fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M29 29 L41 41', stroke: 'currentColor', 'stroke-width': 5, 'stroke-linecap': 'round' }]
  ],
  recargar: [
    ['path', { d: 'M38 24 A14 14 0 1 1 33 13', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M27 5 L39 9 L35 21 Z' }]
  ],
  salir: [
    ['path', { d: 'M20 8H9v32h11', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M19 24h20 M31 15l9 9-9 9', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }]
  ],
  marca: [['path', { d: 'M8 25 L19 36 L40 13', fill: 'none', stroke: 'currentColor', 'stroke-width': 5 }]],
  siguiente: [['path', { d: 'M9 8 L31 24 L9 40 Z M34 8h6v32h-6z' }]],
  casa: [['path', { d: 'M6 22 L24 7 L42 22 V41 H29 V29 H19 V41 H6 Z' }]],
  peli: [
    ['rect', { x: 5, y: 12, width: 38, height: 28, rx: 4, fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M5 20h38 M15 12l-5 8 M26 12l-5 8 M37 12l-5 8', fill: 'none', stroke: 'currentColor', 'stroke-width': 3 }]
  ],
  tele: [
    ['rect', { x: 4, y: 8, width: 40, height: 26, rx: 4, fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }],
    ['path', { d: 'M15 42h18 M24 34v8', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }]
  ],
  capas: [
    ['path', { d: 'M24 6 L43 16 L24 26 L5 16 Z' }],
    ['path', { d: 'M8 24 L24 32.5 L40 24 M8 32 L24 40.5 L40 32', fill: 'none', stroke: 'currentColor', 'stroke-width': 4 }]
  ],
  ajustes: [
    ['path', { d: 'M5 12h38 M5 24h38 M5 36h38', fill: 'none', stroke: 'currentColor', 'stroke-width': 4, 'stroke-linecap': 'round' }],
    ['circle', { cx: 15, cy: 12, r: 6 }],
    ['circle', { cx: 32, cy: 24, r: 6 }],
    ['circle', { cx: 21, cy: 36, r: 6 }]
  ],
  estrella: [['path', { d: 'M24 4 L29.6 17.3 L44 18.5 L33 27.9 L36.4 42 L24 34.4 L11.6 42 L15 27.9 L4 18.5 L18.4 17.3 Z' }]],
  carpeta: [['path', { d: 'M5 11 H19 L23 15 H43 V39 H5 Z', fill: 'none', stroke: 'currentColor', 'stroke-width': 4, 'stroke-linejoin': 'round' }]]
};

MC.icono = function (nombre) {
  var NS = 'http://www.w3.org/2000/svg';
  var svg = document.createElementNS(NS, 'svg');
  svg.setAttribute('viewBox', '0 0 48 48');
  svg.setAttribute('class', 'icono');
  svg.setAttribute('fill', 'currentColor');
  var partes = ICONOS[nombre];
  for (var i = 0; i < partes.length; i++) {
    var p = document.createElementNS(NS, partes[i][0]);
    for (var a in partes[i][1]) p.setAttribute(a, partes[i][1][a]);
    if (partes[i][2]) p.appendChild(document.createTextNode(partes[i][2]));
    svg.appendChild(p);
  }
  return svg;
};

// ── Textos ─────────────────────────────────────────────────────────────

MC.tiempo = function (segundos) {
  segundos = Math.max(0, Math.floor(segundos || 0));
  var h = Math.floor(segundos / 3600), m = Math.floor(segundos / 60) % 60, s = segundos % 60;
  var dos = function (n) { return (n < 10 ? '0' : '') + n; };
  return h ? h + ':' + dos(m) + ':' + dos(s) : m + ':' + dos(s);
};

MC.duracion = function (segundos) {
  var min = Math.max(1, Math.round(segundos / 60));
  return min >= 60 ? Math.floor(min / 60) + ' h ' + (min % 60) + ' min' : min + ' min';
};

MC.tamano = function (bytes) {
  if (bytes >= 1e9) return (bytes / 1e9).toFixed(1).replace('.', ',') + ' GB';
  return Math.max(1, Math.round(bytes / 1e6)) + ' MB';
};

MC.extension = function (ruta) {
  var m = /\.([a-z0-9]+)$/i.exec(ruta);
  return m ? m[1].toUpperCase() : '';
};

MC.sinAcentos = function (texto) {
  texto = String(texto).toLowerCase();
  if (texto.normalize) return texto.normalize('NFD').replace(/[̀-ͯ]/g, '');
  return texto.replace(/[áàä]/g, 'a').replace(/[éèë]/g, 'e').replace(/[íìï]/g, 'i')
    .replace(/[óòö]/g, 'o').replace(/[úùü]/g, 'u').replace(/ñ/g, 'n');
};

// Códigos de idioma de las pistas (ISO 639-1 y 639-2) → clave común de dos letras.
var IDIOMAS = {
  es: ['Español', 'spa', 'esp'], en: ['Inglés', 'eng'], fr: ['Francés', 'fre', 'fra'],
  de: ['Alemán', 'ger', 'deu'], it: ['Italiano', 'ita'], pt: ['Portugués', 'por'],
  ca: ['Catalán', 'cat'], eu: ['Euskera', 'baq', 'eus'], gl: ['Gallego', 'glg'],
  ja: ['Japonés', 'jpn'], ko: ['Coreano', 'kor'], zh: ['Chino', 'chi', 'zho'],
  ru: ['Ruso', 'rus'], nl: ['Neerlandés', 'dut', 'nld'], pl: ['Polaco', 'pol']
};

MC.claveIdioma = function (codigo) {
  codigo = String(codigo || '').toLowerCase();
  for (var clave in IDIOMAS) {
    if (clave === codigo || IDIOMAS[clave].indexOf(codigo) > 0) return clave;
  }
  return codigo;
};

MC.nombreIdioma = function (codigo) {
  var clave = MC.claveIdioma(codigo);
  return IDIOMAS[clave] ? IDIOMAS[clave][0] : '';
};

// ── Lo que se recuerda en la tele ──────────────────────────────────────

MC.leer = function (clave, defecto) {
  try {
    var v = localStorage.getItem('micine.' + clave);
    return v === null ? defecto : JSON.parse(v);
  } catch (e) {
    return defecto;
  }
};

MC.guardar = function (clave, valor) {
  try {
    if (valor === null) localStorage.removeItem('micine.' + clave);
    else localStorage.setItem('micine.' + clave, JSON.stringify(valor));
  } catch (e) { /* sin almacenamiento: se pedirá entrar otra vez */ }
};

// ── Cómo se ven los subtítulos ─────────────────────────────────────────

/** Opciones de cada ajuste: [valor, nombre]. La primera de cada lista no es la de por defecto: lo dice «defecto». */
MC.OPCIONES_SUBS = {
  tamano: { titulo: 'Tamaño', defecto: 'normal',
    valores: [['pequeno', 'Pequeño'], ['normal', 'Normal'], ['grande', 'Grande'], ['enorme', 'Muy grande']] },
  color: { titulo: 'Color', defecto: 'blanco',
    valores: [['blanco', 'Blanco'], ['amarillo', 'Amarillo'], ['cian', 'Azul claro'], ['verde', 'Verde']] },
  fondo: { titulo: 'Fondo', defecto: 'caja',
    valores: [['caja', 'Caja oscura'], ['negro', 'Caja negra'], ['ninguno', 'Sin caja, con borde']] },
  letra: { titulo: 'Letra', defecto: 'normal',
    valores: [['normal', 'Normal'], ['negrita', 'Negrita']] }
};
MC.CLAVES_SUBS = ['tamano', 'color', 'fondo', 'letra'];

/** El estilo guardado en esta tele (lo que falte, como viene). */
MC.estiloSubs = function () {
  var guardado = (MC.leer('preferencias', null) || {}).estiloSubs || {}, estilo = {};
  for (var i = 0; i < MC.CLAVES_SUBS.length; i++) {
    var clave = MC.CLAVES_SUBS[i], valor = guardado[clave];
    estilo[clave] = MC.nombreOpcionSubs(clave, valor) ? valor : MC.OPCIONES_SUBS[clave].defecto;
  }
  return estilo;
};

MC.guardarEstiloSubs = function (estilo) {
  var pref = MC.leer('preferencias', null) || {};
  pref.estiloSubs = estilo;
  MC.guardar('preferencias', pref);
};

/** «Grande», «Amarillo»… (null si ese valor no existe). */
MC.nombreOpcionSubs = function (clave, valor) {
  var valores = MC.OPCIONES_SUBS[clave].valores;
  for (var i = 0; i < valores.length; i++) if (valores[i][0] === valor) return valores[i][1];
  return null;
};

/** El valor siguiente (paso 1) o el anterior (paso -1) de un ajuste, dando la vuelta al llegar al final. */
MC.cambiarOpcionSubs = function (estilo, clave, paso) {
  var valores = MC.OPCIONES_SUBS[clave].valores, j = 0;
  for (var i = 0; i < valores.length; i++) if (valores[i][0] === estilo[clave]) j = i;
  estilo[clave] = valores[(j + paso + valores.length) % valores.length][0];
};

/** Pone en la caja de subtítulos las clases de su estilo (tele.css: st-*, sc-*, sf-*, sl-*). */
MC.pintarEstiloSubs = function (el, estilo) {
  var prefijos = { tamano: 'st-', color: 'sc-', fondo: 'sf-', letra: 'sl-' };
  for (var i = 0; i < MC.CLAVES_SUBS.length; i++) {
    var clave = MC.CLAVES_SUBS[i], valores = MC.OPCIONES_SUBS[clave].valores;
    for (var k = 0; k < valores.length; k++) MC.clase(el, prefijos[clave] + valores[k][0], estilo[clave] === valores[k][0]);
  }
};

// ── Servidor ───────────────────────────────────────────────────────────

/** Igual que la app de Android: «192.168.1.20» → «http://192.168.1.20:8080». */
MC.normalizarServidor = function (texto) {
  var s = String(texto || '').replace(/^\s+|\s+$/g, '').replace(/\/+$/, '');
  if (!s) return '';
  if (!/^https?:\/\//i.test(s)) s = 'http://' + s;
  var m = /^(https?):\/\/([^\/:]+|\[[^\]]+\])(:\d+)?(\/.*)?$/i.exec(s);
  if (m && !m[3] && !m[4] && m[1].toLowerCase() === 'http') s += ':8080';
  return s;
};

MC.api = {
  servidor: '',
  token: '',

  /** Petición a MiCine. fallo recibe {codigo, mensaje}; codigo 0 = no hay conexión.
      Sin conexión, primero se busca MiCine en la red de casa (por si el ordenador ha cambiado de dirección)
      y, si aparece, se repite la petición allí; sinBuscar: no buscar (la repetición). */
  pedir: function (metodo, ruta, datos, ok, fallo, espera, sinBuscar) {
    var x = new XMLHttpRequest(), servidor = this.servidor, terminado = false;
    var acabar = function (codigo, cuerpo) {
      if (terminado) return;
      terminado = true;
      var json = null;
      try { json = cuerpo ? JSON.parse(cuerpo) : null; } catch (e) { /* no era JSON */ }
      if (codigo === 0 && !sinBuscar) {
        return MC.reencontrar(function (otra) {
          if (otra) MC.api.pedir(metodo, ruta, datos, ok, fallo, espera, true);
          else acabarSinBuscar();
        });
      }
      acabarSinBuscar();
      function acabarSinBuscar() {
        if (codigo >= 200 && codigo < 300) {
          if (ok) ok(json || {});
          return;
        }
        if (!fallo) return;
        fallo({
          codigo: codigo,
          mensaje: codigo === 0
            ? 'No encuentro MiCine en ' + servidor.replace(/^https?:\/\//, '') + '. ¿Está encendido el ordenador?'
            : (json && json.error) || 'Error ' + codigo
        });
      }
    };
    try {
      x.open(metodo, servidor + ruta, true);
      x.timeout = espera || 20000;
      if (this.token) x.setRequestHeader('Authorization', 'Bearer ' + this.token);
      if (metodo === 'POST') {
        x.setRequestHeader('X-MiCine', '1');
        x.setRequestHeader('Content-Type', 'application/json');
      }
      x.onreadystatechange = function () {
        if (x.readyState === 4) acabar(x.status, x.responseText);
      };
      x.onerror = x.ontimeout = x.onabort = function () { acabar(0, null); };
      x.send(datos ? JSON.stringify(datos) : null);
    } catch (e) {
      acabar(0, null);
    }
  },

  /** Las rutas de vídeo, carátula y subtítulos llegan firmadas desde el servidor. */
  url: function (ruta) {
    return ruta ? this.servidor + ruta : '';
  }
};

/** Busca MiCine en la red de casa probando el puerto 8080 de cada dirección.
    opciones (todas opcionales): base «192.168.1.» si la tele no sabe su IP (las de 2014), cerca: el último
    número de la dirección de antes (se prueba primero lo de alrededor: el router suele dar una parecida) y puerto. */
MC.buscarEnRed = function (progreso, encontrado, fin, opciones) {
  opciones = opciones || {};
  var ip = null;
  try { ip = webapis.network.getIp(); } catch (e) { /* no es una tele, o es una de 2011-2014 */ }
  var base = ip && /^\d+\.\d+\.\d+\.\d+$/.test(ip) ? ip.split('.').slice(0, 3).join('.') + '.' : opciones.base;
  if (!base) {
    fin(false);
    return { parar: function () {} };
  }
  var puerto = opciones.puerto || 8080;
  var cola = [], hechos = 0, activos = 0, parado = false;
  for (var i = 1; i < 255; i++) if (base + i !== ip) cola.push(i);
  if (opciones.cerca) cola.sort(function (a, b) { return Math.abs(a - opciones.cerca) - Math.abs(b - opciones.cerca); });
  for (i = 0; i < cola.length; i++) cola[i] = base + cola[i];
  var total = cola.length;

  var probar = function (host) {
    var x = new XMLHttpRequest(), url = 'http://' + host + ':' + puerto, listo = false;
    var terminar = function (esMiCine) {
      if (listo) return;
      listo = true;
      activos--;
      hechos++;
      if (parado) return;
      if (esMiCine) {
        parado = true;
        encontrado(url);
        return;
      }
      progreso(hechos / total);
      siguiente();
    };
    activos++;
    try {
      x.open('GET', url + '/api/estado', true);
      x.timeout = 1500;
      x.onreadystatechange = function () {
        if (x.readyState !== 4 || x.status === 0) return;
        var j = null;
        try { j = JSON.parse(x.responseText); } catch (e) { /* otro servicio */ }
        terminar(x.status === 200 && j !== null && typeof j.configurado === 'boolean');
      };
      x.onerror = x.ontimeout = x.onabort = function () { terminar(false); };
      x.send(null);
    } catch (e) {
      terminar(false);
    }
  };

  var siguiente = function () {
    while (!parado && activos < 24 && cola.length) probar(cola.shift());
    if (!parado && activos === 0 && !cola.length) {
      parado = true;
      fin(true);
    }
  };

  siguiente();
  return { parar: function () { parado = true; } };
};

/** Las direcciones de casa (192.168.x.x, 10.x.x.x y 172.16-31.x.x): las únicas en las que tiene sentido buscar. */
function direccionDeCasa(a, b) {
  return a === 10 || (a === 192 && b === 168) || (a === 172 && b >= 16 && b <= 31);
}

/**
 * MiCine no contesta en la dirección guardada: si es una de casa, lo busca en la red (el router puede haber
 * dado otra dirección al ordenador al reiniciarse) y, si aparece, la guarda y sigue con ella. hecho(true) si
 * lo encuentra. Si ya se está buscando, espera a esa búsqueda; tras una que no encontró nada, no se repite
 * hasta pasado un minuto.
 */
MC.reencontrar = function (hecho) {
  if (MC.reencontrando) return MC.reencontrando.push(hecho);
  var m = /^http:\/\/(\d+)\.(\d+)\.(\d+)\.(\d+)(?::(\d+))?$/.exec(MC.api.servidor || '');
  if (!m || !direccionDeCasa(+m[1], +m[2]) || (MC.sinEncontrarHasta && new Date().getTime() < MC.sinEncontrarHasta)) return hecho(false);
  MC.reencontrando = [hecho];
  var anterior = MC.api.servidor;
  if (MC.aviso) MC.aviso('Buscando MiCine en la red de casa…');
  var terminar = function (url) {
    var esperando = MC.reencontrando;
    MC.reencontrando = null;
    if (url) {
      MC.api.servidor = url;
      var sesion = MC.leer('sesion', null);
      if (sesion && sesion.servidor === anterior) {
        sesion.servidor = url;
        MC.guardar('sesion', sesion);
      }
      if (typeof MC_SERVIDOR !== 'undefined' && MC_SERVIDOR === anterior) MC_SERVIDOR = url;
      if (MC.aviso) MC.aviso('MiCine está ahora en ' + url.replace(/^http:\/\//, ''));
      if (MC.diag) MC.diag('MiCine ha cambiado de dirección: ' + anterior + ' → ' + url);
    } else {
      MC.sinEncontrarHasta = new Date().getTime() + 60000;
    }
    for (var i = 0; i < esperando.length; i++) esperando[i](!!url);
  };
  MC.buscarEnRed(function () {}, function (url) { terminar(url); }, function () { terminar(null); },
    { base: m[1] + '.' + m[2] + '.' + m[3] + '.', cerca: +m[4], puerto: +(m[5] || 8080) });
};

// ── Mando a distancia ──────────────────────────────────────────────────

var TECLAS = {
  37: 'izq', 38: 'arr', 39: 'der', 40: 'aba', 13: 'ok',
  10009: 'atras', 27: 'atras',
  415: 'play', 19: 'pausa', 10252: 'playpausa', 413: 'stop',
  417: 'avance', 412: 'retroceso', 34: 'avance', 33: 'retroceso',
  457: 'info', 65376: 'hecho', 65385: 'cancelar',
  427: 'pagArr', 428: 'pagAba'  // CH+ y CH-
};

MC.tecla = function (e) {
  var t = TECLAS[e.keyCode];
  var escribiendo = MC.escribiendo();
  if (!t && e.keyCode === 32 && !escribiendo) t = 'playpausa';
  if (!t && e.keyCode === 8 && !escribiendo) t = 'atras';
  return t || null;
};

MC.escribiendo = function () {
  var a = document.activeElement;
  return !!a && (a.tagName === 'INPUT' || a.tagName === 'TEXTAREA');
};

MC.registrarTeclas = function () {
  var nombres = ['MediaPlayPause', 'MediaPlay', 'MediaPause', 'MediaStop', 'MediaFastForward', 'MediaRewind', 'Info', 'ChannelUp', 'ChannelDown'];
  for (var i = 0; i < nombres.length; i++) {
    try { tizen.tvinputdevice.registerKey(nombres[i]); } catch (e) { /* esta tele no tiene esa tecla */ }
  }
};

MC.cerrarApp = function () {
  try {
    tizen.application.getCurrentApplication().exit();
  } catch (e) {
    window.close();
  }
};
