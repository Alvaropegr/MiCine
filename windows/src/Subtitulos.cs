using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;

namespace MiCine
{
    /// <summary>Respuesta de error de OpenSubtitles (0: sin conexión). Datos: el cuerpo de la respuesta, si lo hay.</summary>
    public sealed class ErrorOpenSubtitles : Exception
    {
        public readonly int Codigo;
        public readonly Objeto Datos;
        public ErrorOpenSubtitles(int codigo, string mensaje, Objeto datos) : base(mensaje) { Codigo = codigo; Datos = datos; }

        /// <summary>406 con «remaining»: se ha gastado el cupo de descargas del día.</summary>
        public bool SinCupo { get { return Codigo == 406 && Datos != null && Datos.Contiene("remaining"); } }

        /// <summary>La sesión (token) ha caducado o no vale: hay que volver a entrar.</summary>
        public bool SesionCaducada
        {
            get
            {
                string m = Datos != null ? Datos["message"] as string : null;
                return (Codigo == 401 || Codigo == 406 || Codigo == 500) && m != null && m.IndexOf("token", StringComparison.OrdinalIgnoreCase) >= 0;
            }
        }
    }

    /// <summary>
    /// La API de opensubtitles.com (v1). La clave de API la crea el usuario para su propio MiCine (en su
    /// perfil de opensubtitles.com, «API consumers»). Con su usuario y contraseña, cada descarga cuenta en su
    /// propio cupo (20 al día con la cuenta gratuita); sin entrar, OpenSubtitles deja 5 al día por IP.
    /// Normas: https://opensubtitles.stoplight.io/docs/opensubtitles-api (Terms of use for integrators).
    /// </summary>
    public sealed class OpenSubtitles
    {
        /// <summary>OpenSubtitles pide un User-Agent con el nombre de la app y su versión.</summary>
        public const string AGENTE = "MiCine v1.5";
        static readonly byte[] Entropia = Encoding.UTF8.GetBytes("MiCine · OpenSubtitles");
        readonly string clave, usuario, contrasena, urlFija;
        string baseUrl, token;
        DateTime tokenCaduca;

        /// <summary>Descargas al día que permite la cuenta (lo dice al entrar; 0 si aún no se sabe).</summary>
        public int CupoCuenta;

        static OpenSubtitles()
        {
            try { ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12; } catch (Exception) { }
        }

        public OpenSubtitles(string clave, string usuario, string contrasena)
        {
            this.clave = (clave ?? "").Trim();
            this.usuario = (usuario ?? "").Trim();
            this.contrasena = contrasena ?? "";
            // Para las pruebas, un OpenSubtitles de mentira en este ordenador.
            urlFija = Environment.GetEnvironmentVariable("MICINE_OS_URL");
            baseUrl = (urlFija ?? "https://api.opensubtitles.com/api/v1").TrimEnd('/');
        }

        public bool ConCuenta { get { return usuario != "" && contrasena != ""; } }

        // ── la contraseña en config.json, cifrada para este usuario de Windows ──

        public static string Proteger(string texto)
        {
            if (string.IsNullOrEmpty(texto)) return "";
            byte[] cifrado = ProtectedData.Protect(Encoding.UTF8.GetBytes(texto), Entropia, DataProtectionScope.CurrentUser);
            return "dpapi:" + Convert.ToBase64String(cifrado);
        }

        public static string Desproteger(string guardado)
        {
            if (string.IsNullOrEmpty(guardado)) return "";
            if (!guardado.StartsWith("dpapi:", StringComparison.Ordinal)) return guardado; // escrita a mano en config.json
            try
            {
                byte[] claro = ProtectedData.Unprotect(Convert.FromBase64String(guardado.Substring(6)), Entropia, DataProtectionScope.CurrentUser);
                return Encoding.UTF8.GetString(claro);
            }
            catch (Exception) { return ""; } // cifrada por otro usuario de Windows o en otro ordenador
        }

        // ── peticiones ──

        /// <summary>
        /// Parámetros en orden alfabético, en minúsculas y con «+» en los espacios: así OpenSubtitles no
        /// redirige la petición (lo pide en sus «Best practices»).
        /// </summary>
        static string Consulta(SortedDictionary<string, string> parametros)
        {
            var sb = new StringBuilder();
            foreach (var kv in parametros)
            {
                if (sb.Length > 0) sb.Append('&');
                sb.Append(kv.Key).Append('=').Append(Uri.EscapeDataString(Py.Lower(kv.Value)).Replace("%20", "+"));
            }
            return sb.ToString();
        }

        HttpWebRequest Crear(string url, string metodo)
        {
            var p = (HttpWebRequest)WebRequest.Create(url);
            p.Method = metodo;
            p.Timeout = 20000;
            p.ReadWriteTimeout = 20000;
            p.Accept = "*/*"; // sin él, OpenSubtitles a veces responde 406 sin más
            p.UserAgent = AGENTE;
            return p;
        }

        Objeto Pedir(string metodo, string ruta, string consulta, Objeto cuerpo, bool conSesion)
        {
            var p = Crear(baseUrl + ruta + (string.IsNullOrEmpty(consulta) ? "" : "?" + consulta), metodo);
            p.Headers["Api-Key"] = clave;
            if (conSesion && token != null) p.Headers["Authorization"] = "Bearer " + token;
            try
            {
                if (cuerpo != null)
                {
                    byte[] b = Py.Utf8.GetBytes(Json.Escribir(cuerpo));
                    p.ContentType = "application/json";
                    p.ContentLength = b.Length;
                    using (var s = p.GetRequestStream()) s.Write(b, 0, b.Length);
                }
                using (var r = (HttpWebResponse)p.GetResponse())
                {
                    var o = LeerJson(r);
                    if (o == null) throw new ErrorOpenSubtitles(0, "Respuesta de OpenSubtitles no válida", null);
                    return o;
                }
            }
            catch (WebException e)
            {
                var r = e.Response as HttpWebResponse;
                if (r == null) throw new ErrorOpenSubtitles(0, "Sin conexión con OpenSubtitles", null);
                int codigo = (int)r.StatusCode;
                Objeto datos = null;
                try { datos = LeerJson(r); } catch (Exception) { }
                r.Close();
                throw new ErrorOpenSubtitles(codigo, Mensaje(codigo, datos), datos);
            }
        }

        static Objeto LeerJson(HttpWebResponse r)
        {
            using (var flujo = r.GetResponseStream())
            using (var lector = new StreamReader(flujo, Encoding.UTF8))
            {
                string texto = lector.ReadToEnd();
                try { return Json.Leer(texto) as Objeto; }
                catch (ErrorJson) { return null; }
            }
        }

        static string Mensaje(int codigo, Objeto datos)
        {
            if (codigo == 401) return "OpenSubtitles no acepta el usuario o la contraseña";
            if (codigo == 403) return "OpenSubtitles no acepta la clave de API";
            if (codigo == 429) return "Demasiadas peticiones seguidas a OpenSubtitles";
            if (codigo == 406 && datos != null && datos.Contiene("remaining")) return "Se ha acabado el cupo de subtítulos de hoy";
            return "OpenSubtitles respondió " + codigo;
        }

        /// <summary>Entra con la cuenta (si la hay) y guarda la sesión: vale 24 horas.</summary>
        public void Entrar()
        {
            if (!ConCuenta || (token != null && DateTime.UtcNow < tokenCaduca)) return;
            token = null;
            var r = Pedir("POST", "/login", null, new Objeto { { "username", usuario }, { "password", contrasena } }, false);
            string t = r["token"] as string;
            if (string.IsNullOrEmpty(t)) throw new ErrorOpenSubtitles(0, "OpenSubtitles no ha dado la sesión", r);
            token = t;
            tokenCaduca = DateTime.UtcNow.AddHours(23);
            // Después de entrar hay que seguir en el servidor que diga (el de los VIP es otro).
            string otro = r["base_url"] as string;
            if (urlFija == null && otro != null && Regex.IsMatch(otro, @"\A[a-z0-9.-]+\.opensubtitles\.com\z"))
                baseUrl = "https://" + otro + "/api/v1";
            var u = r.ObjetoDe("user");
            if (u != null && Py.EsNumero(u["allowed_downloads"])) CupoCuenta = (int)Py.ANumero(u["allowed_downloads"]);
        }

        public void OlvidarSesion() { token = null; }

        /// <summary>Los códigos de los subtítulos en español que tiene OpenSubtitles («es» y los que haya), separados por comas.</summary>
        public string IdiomasEspanol()
        {
            var r = Pedir("GET", "/infos/languages", null, null, false);
            var codigos = new List<string>();
            foreach (object x in r["data"] as List<object> ?? new List<object>())
            {
                var o = x as Objeto;
                string c = o != null ? o["language_code"] as string : null, n = o != null ? o["language_name"] as string : null;
                if (c != null && n != null && n.IndexOf("spanish", StringComparison.OrdinalIgnoreCase) >= 0 && Regex.IsMatch(c, @"\A[a-zA-Z-]{2,8}\z"))
                    codigos.Add(Py.Lower(c));
            }
            if (codigos.Count == 0) codigos.Add("es");
            codigos.Sort(StringComparer.Ordinal);
            return string.Join(",", codigos.Distinct());
        }

        public List<Objeto> Buscar(SortedDictionary<string, string> parametros)
        {
            var r = Pedir("GET", "/subtitles", Consulta(parametros), null, true);
            return (r["data"] as List<object> ?? new List<object>()).OfType<Objeto>().ToList();
        }

        public sealed class Descarga
        {
            public byte[] Datos;
            public int Quedan = -1;
            public DateTime? Renueva;
        }

        /// <summary>Pide el enlace (aquí se gasta una del cupo) y baja el archivo .srt (UTF-8).</summary>
        public Descarga Descargar(long idArchivo)
        {
            var r = Pedir("POST", "/download", null, new Objeto { { "file_id", idArchivo } }, true);
            string enlace = r["link"] as string;
            if (string.IsNullOrEmpty(enlace) || !Uri.IsWellFormedUriString(enlace, UriKind.Absolute))
                throw new ErrorOpenSubtitles(0, "OpenSubtitles no ha dado el enlace de descarga", r);
            var d = new Descarga
            {
                Quedan = Py.EsNumero(r["remaining"]) ? (int)Py.ANumero(r["remaining"]) : -1,
                Renueva = Fecha(r["reset_time_utc"] as string),
            };
            var p = Crear(enlace, "GET");
            try
            {
                using (var resp = (HttpWebResponse)p.GetResponse())
                using (var flujo = resp.GetResponseStream())
                using (var memoria = new MemoryStream())
                {
                    flujo.CopyTo(memoria);
                    if (memoria.Length > 20 * 1024 * 1024) throw new ErrorOpenSubtitles(0, "Subtítulo demasiado grande", null);
                    d.Datos = memoria.ToArray();
                }
            }
            catch (WebException e)
            {
                var resp = e.Response as HttpWebResponse;
                int codigo = resp != null ? (int)resp.StatusCode : 0;
                if (resp != null) resp.Close();
                throw new ErrorOpenSubtitles(codigo, codigo == 0 ? "Sin conexión con OpenSubtitles" : "OpenSubtitles respondió " + codigo + " al bajar el archivo", null);
            }
            return d;
        }

        public static DateTime? Fecha(string texto)
        {
            DateTime d;
            if (texto != null && DateTime.TryParse(texto, CultureInfo.InvariantCulture,
                DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out d)) return d;
            return null;
        }

        /// <summary>
        /// La huella del archivo que usa OpenSubtitles: el tamaño más la suma (en bloques de 64 bits) de los
        /// primeros y los últimos 64 KB. Con ella encuentra los subtítulos hechos justo para ese archivo.
        /// </summary>
        public static string Hash(string ruta)
        {
            const int TROZO = 65536;
            using (var f = new FileStream(ruta, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
            {
                long tamano = f.Length;
                if (tamano < TROZO * 2) return null;
                ulong h = (ulong)tamano;
                var b = new byte[TROZO];
                LeerEntero(f, b);
                h = Sumar(h, b);
                f.Seek(-TROZO, SeekOrigin.End);
                LeerEntero(f, b);
                h = Sumar(h, b);
                return h.ToString("x16");
            }
        }

        static void LeerEntero(Stream f, byte[] b)
        {
            int leido = 0;
            while (leido < b.Length)
            {
                int n = f.Read(b, leido, b.Length - leido);
                if (n <= 0) throw new EndOfStreamException();
                leido += n;
            }
        }

        static ulong Sumar(ulong h, byte[] b)
        {
            unchecked
            {
                for (int i = 0; i < b.Length; i += 8) h += BitConverter.ToUInt64(b, i);
            }
            return h;
        }
    }

    /// <summary>
    /// Los subtítulos en español que faltan, de opensubtitles.com y en segundo plano. Para el anime (o para
    /// todo lo que no está en español) busca por la ficha de TMDB (serie, temporada y episodio, o película) y
    /// por la huella del archivo, elige el mejor y lo deja junto al vídeo como «nombre.es.opensubtitles.srt»:
    /// así lo ven la web, las apps y el DLNA como cualquier otro. Lo que alguien empieza a ver va primero.
    /// Lo hecho se apunta en datos\opensubtitles.json para no repetir búsquedas ni gastar el cupo del día.
    /// </summary>
    public sealed class SubtitulosAuto
    {
        public const string ANIME = "anime", TODO = "todo", NADA = "no";
        /// <summary>Así se llaman los que baja MiCine (la etiqueta sale «Español (OpenSubtitles.com)»).</summary>
        public const string SUFIJO = ".es.opensubtitles.srt";
        const int CADA_CUANTO = 15 * 60 * 1000;
        const long REPETIR_SIN_SUBTITULOS = 7 * 24 * 3600, REPETIR_FALLO = 24 * 3600, REPETIR_IDIOMAS = 30L * 24 * 3600;

        readonly string archivo;
        readonly Func<List<Objeto>> listar;
        readonly Func<string, string> resolver;
        readonly Identificacion ident;
        readonly Conversor conversor;
        readonly object cerrojo = new object();
        readonly AutoResetEvent despertar = new AutoResetEvent(false);
        readonly Objeto datos;
        OpenSubtitles cliente;
        string que = NADA;
        List<Objeto> cola = new List<Objeto>();
        HashSet<string> vistas = new HashSet<string>(StringComparer.Ordinal); // las rutas de la última revisión
        readonly List<string> primero = new List<string>();
        DateTime colaHecha = DateTime.MinValue, pausaHasta = DateTime.MinValue;
        volatile bool activo, parado, cambios;
        volatile string estado;
        volatile bool estadoEsError;

        /// <summary>Para la ventana: lo que queda por mirar, lo bajado hoy y lo que queda del cupo (-1: no se sabe).</summary>
        public volatile int Pendientes, BajadosHoy, Quedan = -1;
        public DateTime? Renueva;

        public SubtitulosAuto(string carpetaDatos, Func<List<Objeto>> listar, Func<string, string> resolver,
            Identificacion ident, Conversor conversor, Objeto configuracion)
        {
            archivo = Path.Combine(carpetaDatos, "opensubtitles.json");
            this.listar = listar;
            this.resolver = resolver;
            this.ident = ident;
            this.conversor = conversor;
            Objeto leidos = null;
            try { leidos = Json.LeerArchivo(archivo, null) as Objeto; }
            catch (Exception e) { Registro.Anotar("datos\\opensubtitles.json está dañado y se empieza de cero: " + e.Message); }
            datos = leidos ?? new Objeto { { "version", 1L } };
            if (datos.ObjetoDe("videos") == null) datos["videos"] = new Objeto();
            if (datos["dia"] as string == Hoy() && Py.EsNumero(datos["bajados_dia"])) BajadosHoy = (int)Py.ANumero(datos["bajados_dia"]);
            Configurar(configuracion);
        }

        Objeto Videos { get { return datos.ObjetoDe("videos"); } }

        static string Hoy() { return DateTime.UtcNow.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture); }

        static string Texto(Objeto o, string clave)
        {
            string s = o != null ? o[clave] as string : null;
            return s == null ? "" : s.Trim();
        }

        /// <summary>Lo de config.json («opensubtitles»: clave, usuario, contraseña y para qué).</summary>
        public void Configurar(Objeto conf)
        {
            string clave = Texto(conf, "clave"), usuario = Texto(conf, "usuario");
            string contrasena = OpenSubtitles.Desproteger(conf != null ? conf["contrasena"] as string : null);
            string modo = Texto(conf, "que");
            if (modo != TODO && modo != NADA) modo = ANIME;
            lock (cerrojo)
            {
                cliente = clave == "" ? null : new OpenSubtitles(clave, usuario, contrasena);
                que = modo;
                colaHecha = DateTime.MinValue;
                pausaHasta = DateTime.MinValue;
            }
            parado = false;
            PonerEstado(null, false);
            despertar.Set();
        }

        public bool ConClave { get { lock (cerrojo) return cliente != null; } }
        public bool ConCuenta { get { lock (cerrojo) return cliente != null && cliente.ConCuenta; } }
        public string Que { get { lock (cerrojo) return que; } }
        public string Estado { get { return estado; } }
        public bool EstadoEsError { get { return estadoEsError; } }

        void PonerEstado(string texto, bool error)
        {
            estado = texto;
            estadoEsError = error;
        }

        public void Arrancar()
        {
            activo = true;
            new Thread(Trabajar) { IsBackground = true, Name = "MiCine: subtítulos" }.Start();
        }

        public void Parar()
        {
            activo = false;
            despertar.Set();
        }

        /// <summary>Alguien empieza a ver este vídeo: si le faltan subtítulos, se buscan ya.</summary>
        public void Prioridad(string ruta)
        {
            if (string.IsNullOrEmpty(ruta)) return;
            lock (cerrojo)
            {
                if (cliente == null || que == NADA) return;
                primero.Remove(ruta);
                primero.Insert(0, ruta);
                if (primero.Count > 20) primero.RemoveAt(primero.Count - 1);
                // Un vídeo nuevo (aún no revisado): se revisa la biblioteca ya, sin esperar.
                if (!vistas.Contains(ruta)) colaHecha = DateTime.MinValue;
            }
            despertar.Set();
        }

        // ── qué falta ────────────────────────────────────────────────────

        static bool EsEspanol(string idioma, string titulo)
        {
            string i = Py.Lower(idioma ?? "");
            if (i == "es" || i == "spa" || i == "esp" || i == "sp" || i.StartsWith("es-", StringComparison.Ordinal)) return true;
            string t = Py.Lower(titulo ?? "");
            return t.Contains("español") || t.Contains("espanol") || t.Contains("castellano") || t.Contains("spanish") || t.Contains("latino");
        }

        /// <summary>¿Tiene ya al lado unos subtítulos en español (.srt o .vtt)?</summary>
        static bool TieneEspanolAlLado(Objeto p)
        {
            foreach (object x in p["subtitulos"] as List<object> ?? new List<object>())
            {
                var s = x as Objeto;
                if (s != null && EsEspanol(s["idioma"] as string, s["etiqueta"] as string)) return true;
            }
            return false;
        }

        /// <summary>Si hay que (volver a) mirar un vídeo según lo apuntado.</summary>
        static bool Repetir(Objeto v, Objeto p, long ahora)
        {
            if (Py.ANumero(v["tamano"] ?? 0L) != Py.ANumero(p["tamano"] ?? 0L)) return true; // el archivo ha cambiado
            string e = v["estado"] as string;
            long fecha = (long)Py.ANumero(v["fecha"] ?? 0L);
            if (e == "no_hay") return ahora - fecha >= REPETIR_SIN_SUBTITULOS;
            if (e == "fallo") return ahora - fecha >= REPETIR_FALLO;
            return false; // bajado, o ya en español: no se vuelve a gastar cupo
        }

        void RehacerCola(string modo)
        {
            var peliculas = listar();
            List<object> secciones;
            ident.Clasificar(peliculas, out secciones);
            long ahora = Py.AhoraEntero();
            // Lo más reciente primero (por obra) y, dentro de cada serie, en orden de temporada y episodio.
            var fechaObra = new Dictionary<string, long>(StringComparer.Ordinal);
            foreach (var p in peliculas)
            {
                string obra = p["obra"] as string ?? (string)p["ruta"];
                long f = (long)Py.ANumero(p["fecha"] ?? 0L), antes;
                if (!fechaObra.TryGetValue(obra, out antes) || f > antes) fechaObra[obra] = f;
            }
            var candidatos = new List<Objeto>();
            var todas = new HashSet<string>(StringComparer.Ordinal);
            lock (cerrojo)
            {
                var videos = Videos;
                foreach (var p in peliculas)
                {
                    string ruta = (string)p["ruta"];
                    todas.Add(ruta);
                    if (p["descargando"] != null) continue; // a medio bajar: la huella aún no vale
                    if (modo == ANIME && (p["seccion"] as string) != Identificacion.ANIME) continue;
                    // Solo lo identificado con TMDB: los vídeos propios (sección MiCine) no se buscan fuera.
                    if (!Regex.IsMatch(p["obra"] as string ?? "", @"\A(?:tv|movie):\d+\z")) continue;
                    if (TieneEspanolAlLado(p)) continue;
                    var v = videos.ObjetoDe(ruta);
                    if (v != null && !Repetir(v, p, ahora)) continue;
                    candidatos.Add(p);
                }
            }
            var ordenados = candidatos
                .OrderByDescending(p => fechaObra[p["obra"] as string ?? (string)p["ruta"]])
                .ThenBy(p => p["obra"] as string ?? "", StringComparer.Ordinal)
                .ThenBy(p => p["temporada"] == null ? -1 : Py.ANumero(p["temporada"]))
                .ThenBy(p => p["episodio"] == null ? -1 : Py.ANumero(p["episodio"]))
                .ThenBy(p => (string)p["ruta"], StringComparer.Ordinal)
                .ToList();
            lock (cerrojo)
            {
                cola = ordenados;
                vistas = todas;
                colaHecha = DateTime.UtcNow;
                Pendientes = cola.Count;
            }
        }

        Objeto Siguiente(string modo)
        {
            bool rehacer;
            lock (cerrojo) rehacer = (DateTime.UtcNow - colaHecha).TotalMilliseconds >= CADA_CUANTO;
            if (rehacer) RehacerCola(modo);
            lock (cerrojo)
            {
                while (primero.Count > 0)
                {
                    string r = primero[0];
                    primero.RemoveAt(0);
                    int i = cola.FindIndex(x => (string)x["ruta"] == r);
                    if (i < 0) continue; // no le falta nada (o no es de lo que se busca)
                    var p = cola[i];
                    cola.RemoveAt(i);
                    Pendientes = cola.Count;
                    return p;
                }
                if (cola.Count == 0) return null;
                var s = cola[0];
                cola.RemoveAt(0);
                Pendientes = cola.Count;
                return s;
            }
        }

        void Devolver(Objeto p)
        {
            lock (cerrojo)
            {
                cola.Insert(0, p);
                Pendientes = cola.Count;
            }
        }

        void Apuntar(Objeto p, string estadoVideo, Objeto extra)
        {
            var v = new Objeto { { "estado", estadoVideo }, { "fecha", Py.AhoraEntero() }, { "tamano", p["tamano"] } };
            if (extra != null) foreach (var kv in extra) v[kv.Key] = kv.Value;
            lock (cerrojo) Videos[(string)p["ruta"]] = v;
            cambios = true;
        }

        // ── trabajador ───────────────────────────────────────────────────

        void Trabajar()
        {
            while (activo)
            {
                Objeto p = null;
                try
                {
                    OpenSubtitles c;
                    string modo;
                    lock (cerrojo) { c = cliente; modo = que; }
                    if (c == null || modo == NADA || parado)
                    {
                        Guardar();
                        despertar.WaitOne(CADA_CUANTO);
                        continue;
                    }
                    DateTime pausa;
                    lock (cerrojo) pausa = pausaHasta;
                    if (DateTime.UtcNow < pausa)
                    {
                        PonerEstado("Cupo de hoy gastado: sigue " + Cuando(pausa), false);
                        Guardar();
                        despertar.WaitOne((int)Math.Max(1000, Math.Min(CADA_CUANTO, (pausa - DateTime.UtcNow).TotalMilliseconds)));
                        continue;
                    }
                    p = Siguiente(modo);
                    if (p == null)
                    {
                        if (!estadoEsError) PonerEstado(null, false);
                        Guardar();
                        despertar.WaitOne(CADA_CUANTO);
                        continue;
                    }
                    Procesar(c, p, modo);
                    PonerEstado(null, false);
                    Guardar();
                    Thread.Sleep(1100); // muy por debajo de las 5 peticiones por segundo que permite
                }
                catch (ErrorOpenSubtitles e)
                {
                    if (p != null) Devolver(p); // no es culpa del vídeo: se vuelve a intentar
                    Tratar(e);
                }
                catch (Exception e)
                {
                    if (p != null) Apuntar(p, "fallo", new Objeto { { "motivo", e.Message } });
                    Registro.Error("Subtítulos de OpenSubtitles", e);
                    Guardar();
                    despertar.WaitOne(60000);
                }
            }
            Guardar();
        }

        void Tratar(ErrorOpenSubtitles e)
        {
            Guardar();
            if (e.SinCupo)
            {
                DateTime? renueva = OpenSubtitles.Fecha(e.Datos["reset_time_utc"] as string);
                lock (cerrojo) pausaHasta = renueva ?? DateTime.UtcNow.AddHours(6);
                Quedan = 0;
                Renueva = renueva;
                PonerEstado("Cupo de hoy gastado: sigue " + Cuando(renueva ?? DateTime.UtcNow.AddHours(6)), false);
                return;
            }
            if (e.Codigo == 401 || e.Codigo == 403)
            {
                // Usuario, contraseña o clave mal: no se insiste (OpenSubtitles bloquea a quien insiste) hasta que se cambien.
                parado = true;
                PonerEstado(e.Message + ": revísalo y pulsa «Guardar»", true);
                Registro.Anotar(e.Message);
                return;
            }
            if (e.Codigo == 429)
            {
                despertar.WaitOne(10000);
                return;
            }
            PonerEstado(e.Codigo == 0 ? "Sin conexión con OpenSubtitles: se reintenta en un rato" : e.Message + ": se reintenta en un rato", true);
            despertar.WaitOne(CADA_CUANTO);
        }

        /// <summary>«a las 01:00», «mañana a las 01:00» o «el 3/12 a las 01:00» (hora de este ordenador).</summary>
        static string Cuando(DateTime utc)
        {
            DateTime l = utc.ToLocalTime();
            string hora = "a las " + l.ToString("HH:mm", CultureInfo.InvariantCulture);
            if (l.Date == DateTime.Now.Date) return hora;
            if (l.Date == DateTime.Now.Date.AddDays(1)) return "mañana " + hora;
            return "el " + l.ToString("d/M", CultureInfo.InvariantCulture) + " " + hora;
        }

        /// <summary>Busca, elige y baja los subtítulos de un vídeo. Lanza ErrorOpenSubtitles si el problema no es del vídeo.</summary>
        void Procesar(OpenSubtitles c, Objeto p, string modo)
        {
            string real = resolver((string)p["ruta"]);
            if (real == null) return; // ya no está
            string titulo = Py.Str(p["titulo"]) + (p["version"] is string ? " (" + (string)p["version"] + ")" : "");
            string nombre = Path.GetFileNameWithoutExtension(real);

            // Para «todo»: una versión en español (lo dice el nombre: SPANISH, castellano, latino…) no los necesita.
            if (modo == TODO && Regex.IsMatch(nombre, @"(?i)spanish|castellano|espa[nñ]ol|latino"))
            {
                Apuntar(p, "en_espanol", null);
                return;
            }

            // ¿Ya lleva dentro subtítulos en español, o el sonido es en español? Entonces no hace falta.
            if (conversor != null)
            {
                Objeto info = null;
                try { info = conversor.Info(real); } catch (Exception) { }
                if (info != null)
                {
                    var subs = (info["subtitulos"] as List<object> ?? new List<object>()).OfType<Objeto>().ToList();
                    if (subs.Any(s => EsEspanol(s["idioma"] as string, s["titulo"] as string)))
                    {
                        Apuntar(p, "ya_tiene", null);
                        return;
                    }
                    var audios = (info["audios"] as List<object> ?? new List<object>()).OfType<Objeto>().ToList();
                    Func<Objeto, bool> enEspanol = a => EsEspanol(a["idioma"] as string, a["titulo"] as string);
                    if (audios.Count > 0 && (modo == TODO ? audios.Any(enEspanol) : audios.All(enEspanol)))
                    {
                        Apuntar(p, "en_espanol", null);
                        return;
                    }
                }
            }

            PonerEstado("Buscando subtítulos para «" + titulo + "»", false);
            string idiomas = Idiomas(c);
            string huella = null;
            try { huella = OpenSubtitles.Hash(real); } catch (Exception) { }

            List<Objeto> resultados = new List<Objeto>();
            var porFicha = PorFicha(p, idiomas, huella);
            if (porFicha != null) resultados = BuscarSinFallar(c, porFicha);
            if (resultados.Count == 0)
            {
                // Sin ficha de TMDB, o con una que OpenSubtitles no conoce: por el nombre del archivo.
                var porNombre = new SortedDictionary<string, string>(StringComparer.Ordinal) { { "languages", idiomas }, { "query", Limpiar(nombre) } };
                if (huella != null) porNombre["moviehash"] = huella;
                Thread.Sleep(300);
                resultados = BuscarSinFallar(c, porNombre);
            }
            var mejor = Elegir(resultados, nombre);
            if (mejor == null)
            {
                Apuntar(p, "no_hay", null);
                return;
            }

            c.Entrar(); // con cuenta, la descarga cuenta en su cupo (sin ella, 5 al día)
            OpenSubtitles.Descarga d;
            try { d = c.Descargar(mejor.IdArchivo); }
            catch (ErrorOpenSubtitles e)
            {
                if (!e.SesionCaducada) throw;
                c.OlvidarSesion();
                c.Entrar();
                d = c.Descargar(mejor.IdArchivo);
            }
            Contar(d);
            // OpenSubtitles los da siempre en UTF-8 (a veces con la marca BOM delante).
            string texto = Encoding.UTF8.GetString(d.Datos ?? new byte[0]).TrimStart('﻿');
            if (!texto.Contains("-->"))
            {
                Apuntar(p, "fallo", new Objeto { { "motivo", "El archivo bajado no es un subtítulo" } });
                return;
            }
            string destino = Path.Combine(Path.GetDirectoryName(real), nombre + SUFIJO);
            try
            {
                string temporal = destino + ".tmp";
                File.WriteAllBytes(temporal, Py.Utf8.GetBytes(texto));
                Nativo.ReemplazarConReintentos(temporal, destino);
            }
            catch (Exception e)
            {
                Apuntar(p, "fallo", new Objeto { { "motivo", "No se pudo guardar junto al vídeo: " + e.Message } });
                Registro.Anotar("No se pudieron guardar los subtítulos de «" + titulo + "» junto al vídeo: " + e.Message);
                return;
            }
            Apuntar(p, "bajado", new Objeto { { "archivo", Path.GetFileName(destino) }, { "release", mejor.Version }, { "id", mejor.IdArchivo } });
            Registro.Anotar("Subtítulos en español de OpenSubtitles para «" + titulo + "»");
        }

        List<Objeto> BuscarSinFallar(OpenSubtitles c, SortedDictionary<string, string> parametros)
        {
            try { return c.Buscar(parametros); }
            catch (ErrorOpenSubtitles e)
            {
                // Una búsqueda que OpenSubtitles no entiende (400, 404…) es como no encontrar nada.
                if (e.Codigo >= 400 && e.Codigo < 500 && e.Codigo != 401 && e.Codigo != 403 && e.Codigo != 429) return new List<Objeto>();
                throw;
            }
        }

        string Idiomas(OpenSubtitles c)
        {
            lock (cerrojo)
            {
                string guardados = datos["idiomas"] as string;
                long fecha = (long)Py.ANumero(datos["idiomas_fecha"] ?? 0L);
                if (!string.IsNullOrEmpty(guardados) && Py.AhoraEntero() - fecha < REPETIR_IDIOMAS) return guardados;
            }
            string codigos;
            try { codigos = c.IdiomasEspanol(); }
            catch (ErrorOpenSubtitles e)
            {
                if (e.Codigo == 401 || e.Codigo == 403 || e.Codigo == 0 || e.Codigo == 429) throw;
                codigos = "es";
            }
            lock (cerrojo)
            {
                datos["idiomas"] = codigos;
                datos["idiomas_fecha"] = Py.AhoraEntero();
            }
            cambios = true;
            return codigos;
        }

        /// <summary>La búsqueda por la ficha de TMDB (null si el vídeo no está identificado).</summary>
        static SortedDictionary<string, string> PorFicha(Objeto p, string idiomas, string huella)
        {
            var m = Regex.Match(p["obra"] as string ?? "", @"\A(tv|movie):0*(\d+)\z");
            if (!m.Success) return null;
            var q = new SortedDictionary<string, string>(StringComparer.Ordinal) { { "languages", idiomas } };
            if (huella != null) q["moviehash"] = huella;
            if (m.Groups[1].Value == "movie") q["tmdb_id"] = m.Groups[2].Value;
            else if (p["temporada"] != null && p["episodio"] != null)
            {
                q["parent_tmdb_id"] = m.Groups[2].Value;
                q["season_number"] = ((long)Py.ANumero(p["temporada"])).ToString(CultureInfo.InvariantCulture);
                q["episode_number"] = ((long)Py.ANumero(p["episodio"])).ToString(CultureInfo.InvariantCulture);
            }
            else return null;
            return q;
        }

        /// <summary>El nombre del archivo como búsqueda: sin puntos ni guiones bajos.</summary>
        static string Limpiar(string nombre)
        {
            return Regex.Replace(Regex.Replace(nombre, @"[._]+", " "), @"\s+", " ").Trim();
        }

        static HashSet<string> Palabras(string s)
        {
            return new HashSet<string>(Regex.Split(Py.Lower(s ?? ""), "[^a-z0-9]+").Where(x => x.Length >= 2), StringComparer.Ordinal);
        }

        sealed class Opcion { public long IdArchivo; public string Version; public double Puntos; }

        /// <summary>
        /// El mejor resultado: el hecho para este mismo archivo (huella), mejor por personas que por una
        /// máquina, de fuentes de confianza, sin anotaciones para sordos, con un nombre de versión parecido al
        /// del archivo y muy descargado.
        /// </summary>
        static Opcion Elegir(List<Objeto> resultados, string nombreArchivo)
        {
            var mias = Palabras(nombreArchivo);
            Opcion mejor = null;
            foreach (var r in resultados)
            {
                var a = r.ObjetoDe("attributes");
                if (a == null || Py.Verdad(a["machine_translated"])) continue;
                var archivos = (a["files"] as List<object> ?? new List<object>()).OfType<Objeto>().ToList();
                if (archivos.Count != 1 || !Py.EsNumero(archivos[0]["file_id"])) continue; // en varios trozos (CD1, CD2): no
                double puntos = 0;
                if (Py.Verdad(a["moviehash_match"])) puntos += 1000;
                if (!Py.Verdad(a["ai_translated"])) puntos += 100;
                if (Py.Verdad(a["from_trusted"])) puntos += 50;
                if (Py.Verdad(a["hearing_impaired"])) puntos -= 20;
                string version = a["release"] as string ?? "";
                puntos += Math.Min(100, Palabras(version).Count(mias.Contains) * 10);
                double descargas = Py.EsNumero(a["download_count"]) ? Py.ANumero(a["download_count"]) : 0;
                puntos += Math.Log10(Math.Max(0, descargas) + 1) * 10;
                if (mejor == null || puntos > mejor.Puntos)
                    mejor = new Opcion { IdArchivo = (long)Py.ANumero(archivos[0]["file_id"]), Version = version, Puntos = puntos };
            }
            return mejor;
        }

        void Contar(OpenSubtitles.Descarga d)
        {
            lock (cerrojo)
            {
                if (datos["dia"] as string != Hoy())
                {
                    datos["dia"] = Hoy();
                    BajadosHoy = 0;
                }
                BajadosHoy++;
                datos["bajados_dia"] = (long)BajadosHoy;
                Quedan = d.Quedan;
                if (d.Renueva != null) Renueva = d.Renueva;
                if (d.Quedan == 0) pausaHasta = d.Renueva ?? DateTime.UtcNow.AddHours(6);
            }
            cambios = true;
        }

        void Guardar()
        {
            if (!cambios) return;
            try
            {
                string texto;
                lock (cerrojo) { texto = Json.EscribirSangrado(datos); cambios = false; }
                string temporal = archivo + ".tmp";
                File.WriteAllBytes(temporal, Py.Utf8.GetBytes(texto));
                Nativo.ReemplazarConReintentos(temporal, archivo);
            }
            catch (Exception e) { Registro.Error("Guardar datos\\opensubtitles.json", e); }
        }

        /// <summary>Cuántos subtítulos ha bajado MiCine en total (para la ventana).</summary>
        public int BajadosEnTotal
        {
            get
            {
                lock (cerrojo)
                {
                    int n = 0;
                    var videos = Videos;
                    foreach (string k in videos.Claves)
                    {
                        var v = videos.ObjetoDe(k);
                        if (v != null && v["estado"] as string == "bajado") n++;
                    }
                    return n;
                }
            }
        }
    }
}
