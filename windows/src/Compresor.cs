using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;
using System.Threading;

namespace MiCine
{
    /// <summary>
    /// Copias más ligeras para descargar en el móvil o la tablet. Lo que pasa de 1080p, es HDR o pesa mucho
    /// para su calidad se convierte una vez a HEVC (como mucho 1920×1080) dentro de un MKV que conserva todos
    /// los idiomas (en estéreo), los subtítulos y los capítulos. Con la tarjeta gráfica (NVENC) va muchas veces
    /// más rápido que en tiempo real. Se hace una cada vez; las copias se guardan en datos\comprimidas y se
    /// borran a los 7 días sin pedirse. Si la copia no sale más pequeña, se descarga el original.
    /// </summary>
    public sealed class Compresor
    {
        const int AJUSTES = 1;               // si cambian los ajustes de conversión, se rehacen las copias
        const int ANCHO_MAX = 1920, ALTO_MAX = 1080;
        const int DIAS_GUARDADA = 7;
        const long TOPE_CARPETA = 150L << 30; // 150 GB: si se pasa, se borran las copias más viejas
        const double PROPORCION_UTIL = 0.85;  // si la copia no baja del 85 % del original, no compensa
        const string EXTENSION = ".mkv";

        // Sonido que ya es ligero y en estéreo: se copia tal cual. El resto pasa a Opus estéreo (transparente a 128k).
        static readonly HashSet<string> AudioLigero = new HashSet<string>(StringComparer.Ordinal) { "aac", "opus", "mp3", "vorbis" };
        static readonly HashSet<string> VideoModerno = new HashSet<string>(StringComparer.Ordinal) { "hevc", "av1", "vp9" };

        // Calidad casi indistinguible del original en una tablet (CQ/CRF 24), con un tope por si hay escenas muy movidas.
        static readonly string[][] Codificadores =
        {
            new[] { "-c:v", "hevc_nvenc", "-preset", "p7", "-tune", "hq", "-rc", "vbr", "-cq", "24", "-b:v", "0",
                    "-maxrate", "15M", "-bufsize", "30M", "-multipass", "fullres", "-spatial-aq", "1", "-temporal-aq", "1",
                    "-rc-lookahead", "32", "-bf", "3", "-profile:v", "main" },
            new[] { "-c:v", "hevc_qsv", "-preset", "slower", "-global_quality", "24", "-look_ahead", "1", "-profile:v", "main" },
            new[] { "-c:v", "hevc_amf", "-quality", "quality", "-rc", "cqp", "-qp_i", "22", "-qp_p", "24", "-qp_b", "26",
                    "-profile:v", "main" },
            new[] { "-c:v", "libx265", "-preset", "medium", "-crf", "23", "-x265-params", "log-level=error" },
        };

        sealed class Trabajo
        {
            public string Clave, Ruta, Final;
            public double Duracion, Hecho, Velocidad;
            public long Original;
            public Process Proceso;
            public volatile bool Cancelado;
        }

        readonly string carpeta;
        readonly Conversor conversor;
        readonly object cerrojo = new object();
        readonly List<Trabajo> cola = new List<Trabajo>();
        readonly Dictionary<string, string> sinCopia = new Dictionary<string, string>(StringComparer.Ordinal); // clave → por qué
        readonly Dictionary<string, string> transferencias = new Dictionary<string, string>(StringComparer.Ordinal);
        readonly AutoResetEvent senal = new AutoResetEvent(false);
        Trabajo actual;
        string[] codificador;
        volatile bool parar;
        Thread hilo;

        public Compresor(string datos, Conversor conversor)
        {
            carpeta = Path.Combine(datos, "comprimidas");
            this.conversor = conversor;
        }

        public void Arrancar()
        {
            if (conversor == null || hilo != null) return;
            parar = false;
            hilo = new Thread(Bucle) { IsBackground = true, Name = "MiCine: copias para descargar" };
            hilo.Start();
        }

        public void Parar()
        {
            parar = true;
            senal.Set();
            lock (cerrojo)
            {
                cola.Clear();
                if (actual != null) Matar(actual);
            }
        }

        // ── lo que pide la app ───────────────────────────────────────────

        /// <summary>
        /// Qué hacer para descargar [ruta] (absoluta): «original» (se baja tal cual), «comprimir» (aún no se ha
        /// pedido; trae lo que ocupará), «preparando» (con su progreso) o «lista» (con su tamaño).
        /// Con [empezar], si hace falta copia y no la hay, se pone en cola.
        /// </summary>
        public Objeto Estado(string ruta, bool empezar)
        {
            if (conversor == null) return Original("Sin FFmpeg no se pueden preparar copias");
            var archivo = new FileInfo(ruta);
            Objeto info = Completa(ruta, archivo);
            string motivo = Motivo(info, archivo.Length);
            if (motivo == null) return Original(null);
            string clave = Clave(archivo);
            string final = Path.Combine(carpeta, clave + EXTENSION);
            if (File.Exists(final))
            {
                try { File.SetLastWriteTimeUtc(final, DateTime.UtcNow); } catch (Exception) { } // así no se borra por vieja
                return new Objeto { { "estado", "lista" }, { "tamano", new FileInfo(final).Length }, { "extension", "mkv" }, { "motivo", motivo } };
            }
            lock (cerrojo)
            {
                string porque;
                if (sinCopia.TryGetValue(clave, out porque)) return Original(porque);
                if (actual != null && actual.Clave == clave) return Preparando(actual, 0);
                int puesto = cola.FindIndex(t => t.Clave == clave);
                if (puesto >= 0) return Preparando(cola[puesto], puesto + (actual != null ? 1 : 0));
                if (!empezar)
                    return new Objeto { { "estado", "comprimir" }, { "estimado", Estimado(info, archivo.Length) }, { "motivo", motivo } };
                if (parar || hilo == null) return Original("MiCine no puede preparar copias ahora");
                var trabajo = new Trabajo
                {
                    Clave = clave, Ruta = ruta, Final = final, Original = archivo.Length,
                    Duracion = Numero(info, "duracion"),
                };
                cola.Add(trabajo);
                senal.Set();
                Registro.Anotar("Preparando para descargar (" + motivo + "): " + Path.GetFileName(ruta));
                return Preparando(trabajo, cola.Count - 1 + (actual != null ? 1 : 0));
            }
        }

        /// <summary>Ya no se quiere (se canceló la descarga): se quita de la cola o se para si estaba en marcha.</summary>
        public void Cancelar(string ruta)
        {
            lock (cerrojo)
            {
                cola.RemoveAll(t => string.Equals(t.Ruta, ruta, StringComparison.OrdinalIgnoreCase));
                if (actual != null && string.Equals(actual.Ruta, ruta, StringComparison.OrdinalIgnoreCase)) Matar(actual);
            }
        }

        /// <summary>La copia lista de [ruta], o null si no la hay.</summary>
        public string Copia(string ruta)
        {
            if (conversor == null) return null;
            try
            {
                string final = Path.Combine(carpeta, Clave(new FileInfo(ruta)) + EXTENSION);
                return File.Exists(final) ? final : null;
            }
            catch (Exception) { return null; }
        }

        static Objeto Original(string porque)
        {
            var o = new Objeto { { "estado", "original" } };
            if (porque != null) o["aviso"] = porque;
            return o;
        }

        static Objeto Preparando(Trabajo t, int delante)
        {
            double progreso = t.Duracion > 0 ? Math.Min(1.0, Math.Max(0.0, t.Hecho / t.Duracion)) : 0.0;
            var o = new Objeto { { "estado", "preparando" }, { "progreso", Math.Round(progreso, 3) }, { "delante", (long)delante } };
            if (t.Velocidad > 0 && t.Duracion > 0) o["faltan"] = (long)Math.Ceiling((t.Duracion - t.Hecho) / t.Velocidad);
            return o;
        }

        // ── qué archivos lo necesitan ────────────────────────────────────

        static string Texto(Objeto o, string clave) { return o == null ? "" : Py.Str(o.Obtener(clave, "")); }

        static double Numero(Objeto o, string clave)
        {
            object v = o == null ? null : o.Obtener(clave, null);
            return Py.EsNumero(v) ? Py.ANumero(v) : 0.0;
        }

        static bool EsHdr(Objeto video)
        {
            string t = Texto(video, "transferencia");
            return t == "smpte2084" || t == "arib-std-b67";
        }

        /// <summary>Por qué conviene una copia (para el registro), o null si el original ya va bien en una tablet.</summary>
        public static string Motivo(Objeto info, long tamano)
        {
            Objeto video = info == null ? null : info.ObjetoDe("video");
            if (video == null) return null;
            double ancho = Numero(video, "ancho"), alto = Numero(video, "alto"), duracion = Numero(info, "duracion");
            if (alto > ALTO_MAX + 8 || ancho > ANCHO_MAX + 8) return "más de 1080p";
            if (EsHdr(video)) return "HDR";
            if (duracion <= 0) return null;
            double mbps = tamano * 8.0 / duracion / 1e6;
            string codec = Texto(video, "codec");
            // HEVC o AV1 ya van comprimidos: solo si son muy pesados (un «remux»). H.264 y anteriores, si pasan de 5 Mbps.
            if (VideoModerno.Contains(codec) ? mbps > 9 : mbps > 5) return Math.Round(mbps, 1).ToString(Py.Inv) + " Mbps";
            return null;
        }

        /// <summary>Lo que ocupará más o menos la copia (unos 3,5 Mbps de imagen en 1080p, más el sonido).</summary>
        static long Estimado(Objeto info, long original)
        {
            Objeto video = info.ObjetoDe("video");
            int ancho, alto;
            Medidas(video, out ancho, out alto);
            double imagen = Math.Max(800e3, 3.5e6 * ancho * alto / (1920.0 * 1080.0));
            double sonido = 0;
            foreach (object a in info.Obtener("audios", null) as List<object> ?? new List<object>())
                sonido += SeCopia(a as Objeto) ? 192e3 : 128e3;
            double total = Numero(info, "duracion") * (imagen + sonido) / 8;
            return (long)Math.Min(total, original * PROPORCION_UTIL);
        }

        /// <summary>Tamaño de salida: cabe en 1920×1080 sin cambiar la forma; siempre par (lo exige HEVC).</summary>
        static void Medidas(Objeto video, out int ancho, out int alto)
        {
            double w = Math.Max(2, Numero(video, "ancho")), h = Math.Max(2, Numero(video, "alto"));
            double escala = Math.Min(1.0, Math.Min(ANCHO_MAX / w, ALTO_MAX / h));
            ancho = Math.Max(2, (int)Math.Round(w * escala / 2) * 2);
            alto = Math.Max(2, (int)Math.Round(h * escala / 2) * 2);
        }

        static bool SeCopia(Objeto audio)
        {
            return audio != null && AudioLigero.Contains(Texto(audio, "codec")) && Numero(audio, "canales") <= 2
                && (Numero(audio, "bitrate") <= 0 || Numero(audio, "bitrate") <= 256e3);
        }

        /// <summary>
        /// La información de <see cref="Conversor.Info"/> y, si es de 10 bits y la cabecera no dice si es HDR, lo que
        /// dice el primer fotograma (algunos archivos solo lo llevan ahí). Se pregunta una vez por archivo.
        /// </summary>
        Objeto Completa(string ruta, FileInfo archivo)
        {
            Objeto info = conversor.Info(ruta);
            Objeto video = info.ObjetoDe("video");
            if (video == null || Texto(video, "transferencia") != "" || Numero(video, "bits") < 10) return info;
            string clave = Clave(archivo), transferencia;
            lock (cerrojo) transferencias.TryGetValue(clave, out transferencia);
            if (transferencia == null)
            {
                transferencia = TransferenciaDelFotograma(ruta);
                lock (cerrojo) transferencias[clave] = transferencia;
            }
            if (transferencia == "") return info;
            // Copias: la información guardada del Conversor la leen otros hilos a la vez.
            Objeto otroVideo = video.Copia();
            otroVideo["transferencia"] = transferencia;
            Objeto otra = info.Copia();
            otra["video"] = otroVideo;
            return otra;
        }

        string TransferenciaDelFotograma(string ruta)
        {
            try
            {
                var args = new List<string> { "-v", "error", "-select_streams", "v:0", "-read_intervals", "%+#1",
                    "-show_entries", "frame=color_transfer", "-of", "default=nw=1:nk=1", "file:" + ruta };
                var psi = new ProcessStartInfo(conversor.Ffprobe, string.Join(" ", args.ConvertAll(Conversor.Citar)))
                {
                    UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true,
                    StandardOutputEncoding = Encoding.UTF8,
                };
                using (var p = Process.Start(psi))
                {
                    p.BeginErrorReadLine();
                    string salida = p.StandardOutput.ReadToEnd();
                    if (!p.WaitForExit(30000)) { try { p.Kill(); } catch (Exception) { } return ""; }
                    string primera = salida.Split('\n')[0].Trim();
                    return primera == "unknown" ? "" : primera;
                }
            }
            catch (Exception) { return ""; }
        }

        string Clave(FileInfo archivo)
        {
            return Cripto.Sha256Hex(archivo.FullName.ToLowerInvariant() + "|" + archivo.Length + "|"
                + archivo.LastWriteTimeUtc.Ticks + "|" + AJUSTES).Substring(0, 24);
        }

        // ── la conversión ────────────────────────────────────────────────

        void Bucle()
        {
            try { Directory.CreateDirectory(carpeta); } catch (Exception e) { Registro.Error("Carpeta de copias para descargar", e); }
            Limpiar();
            while (!parar)
            {
                Trabajo t = null;
                lock (cerrojo)
                {
                    if (cola.Count > 0)
                    {
                        t = cola[0];
                        cola.RemoveAt(0);
                        actual = t;
                    }
                }
                if (t == null)
                {
                    senal.WaitOne(TimeSpan.FromHours(6));
                    if (!parar) Limpiar();
                    continue;
                }
                try { Convertir(t); }
                catch (Exception e)
                {
                    Registro.Error("Preparando " + Path.GetFileName(t.Ruta), e);
                    lock (cerrojo) sinCopia[t.Clave] = "No se pudo preparar la copia";
                }
                finally
                {
                    lock (cerrojo) actual = null;
                    BorrarSiExiste(t.Final + ".part");
                }
                Limpiar();
            }
        }

        void Convertir(Trabajo t)
        {
            if (codificador == null) codificador = ElegirCodificador();
            Objeto info = Completa(t.Ruta, new FileInfo(t.Ruta));
            List<string> args = Argumentos(t, info, codificador);
            var errores = new StringBuilder();
            var reloj = Stopwatch.StartNew();
            var psi = new ProcessStartInfo(conversor.Ffmpeg, string.Join(" ", args.ConvertAll(Conversor.Citar)))
            {
                UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardOutput = true, RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8,
            };
            Process p;
            lock (cerrojo)
            {
                if (t.Cancelado || parar) return;
                p = Process.Start(psi);
                t.Proceso = p;
            }
            try { p.PriorityClass = ProcessPriorityClass.BelowNormal; } catch (Exception) { } // el ordenador sigue fluido
            p.ErrorDataReceived += delegate (object o, DataReceivedEventArgs e)
            {
                if (e.Data == null) return;
                lock (errores) if (errores.Length < 8000) errores.AppendLine(e.Data);
            };
            p.BeginErrorReadLine();
            // -progress escribe «clave=valor» cada medio segundo: por dónde va y a qué velocidad.
            string linea;
            while ((linea = p.StandardOutput.ReadLine()) != null)
            {
                int igual = linea.IndexOf('=');
                if (igual <= 0) continue;
                string k = linea.Substring(0, igual), v = linea.Substring(igual + 1).Trim();
                long us;
                double x;
                if ((k == "out_time_us" || k == "out_time_ms") && long.TryParse(v, NumberStyles.Integer, Py.Inv, out us) && us > 0)
                    t.Hecho = us / 1e6;
                else if (k == "speed" && double.TryParse(v.TrimEnd('x'), NumberStyles.Float, Py.Inv, out x) && x > 0)
                    t.Velocidad = x;
            }
            p.WaitForExit();
            int codigo = p.ExitCode;
            p.Dispose();
            if (t.Cancelado || parar) return;
            string parte = t.Final + ".part";
            if (codigo != 0 || !File.Exists(parte))
            {
                string detalle;
                lock (errores) detalle = errores.ToString().Trim();
                Registro.Anotar("No se pudo preparar " + Path.GetFileName(t.Ruta) + " (código " + codigo + "): "
                    + (detalle.Length > 600 ? detalle.Substring(detalle.Length - 600) : detalle));
                lock (cerrojo) sinCopia[t.Clave] = "No se pudo preparar la copia: se descarga el original";
                return;
            }
            long tamano = new FileInfo(parte).Length;
            if (tamano >= t.Original * PROPORCION_UTIL)
            {
                Registro.Anotar("La copia de " + Path.GetFileName(t.Ruta) + " no ahorra espacio: se descargará el original");
                lock (cerrojo) sinCopia[t.Clave] = null;
                return;
            }
            File.Move(parte, t.Final);
            Registro.Anotar("Lista para descargar en " + Math.Round(reloj.Elapsed.TotalMinutes) + " min: "
                + Path.GetFileName(t.Ruta) + " (" + Mb(t.Original) + " → " + Mb(tamano) + ")");
        }

        static string Mb(long bytes) { return (bytes / (1024 * 1024)).ToString(Py.Inv) + " MB"; }

        static List<string> Argumentos(Trabajo t, Objeto info, string[] codificador)
        {
            Objeto video = info.ObjetoDe("video");
            var args = new List<string> { "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-nostats", "-progress", "pipe:1",
                "-i", "file:" + t.Ruta, "-map", "0:V:0", "-map", "0:a?", "-map", "0:s?", "-map", "0:t?" };

            args.Add("-vf");
            args.Add(Filtro(video));
            args.AddRange(codificador);
            args.AddRange(new[] { "-g", "240" });
            // Tras pasar el HDR a colores normales, que el archivo lo diga (si no, el reproductor lo trataría como HDR).
            if (EsHdr(video)) args.AddRange(new[] { "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709" });

            var audios = info.Obtener("audios", null) as List<object> ?? new List<object>();
            for (int i = 0; i < audios.Count; i++)
            {
                string n = i.ToString(Py.Inv);
                if (SeCopia(audios[i] as Objeto)) args.AddRange(new[] { "-c:a:" + n, "copy" });
                else args.AddRange(new[] { "-c:a:" + n, "libopus", "-b:a:" + n, "128k", "-ac:a:" + n, "2" });
            }
            // Subtítulos tal cual (MKV admite texto, ASS con su estilo y los de imagen); los de MP4 se pasan a SRT.
            var subs = info.Obtener("subtitulos", null) as List<object> ?? new List<object>();
            for (int i = 0; i < subs.Count; i++)
            {
                string n = i.ToString(Py.Inv);
                args.AddRange(new[] { "-c:s:" + n, Texto(subs[i] as Objeto, "codec") == "mov_text" ? "srt" : "copy" });
            }
            args.AddRange(new[] { "-c:t", "copy", "-max_muxing_queue_size", "4096", "-f", "matroska", "file:" + t.Final + ".part" });
            return args;
        }

        /// <summary>Quitar el entrelazado si lo hay, reducir a 1080p y, si es HDR, pasarlo a colores normales.</summary>
        static string Filtro(Objeto video)
        {
            var partes = new List<string>();
            string campo = Texto(video, "campo");
            if (campo == "tt" || campo == "bb" || campo == "tb" || campo == "bt") partes.Add("bwdif=mode=send_frame:deint=interlaced");
            int ancho, alto;
            Medidas(video, out ancho, out alto);
            if (ancho != (int)Numero(video, "ancho") || alto != (int)Numero(video, "alto"))
                partes.Add("scale=" + ancho.ToString(Py.Inv) + ":" + alto.ToString(Py.Inv) + ":flags=lanczos");
            if (EsHdr(video))
            {
                // Las tabletas casi nunca muestran HDR: sin esto se verían los colores lavados.
                partes.Add("zscale=tin=" + Texto(video, "transferencia") + ":pin=bt2020:min=bt2020nc:t=linear:npl=100");
                partes.Add("format=gbrpf32le");
                partes.Add("zscale=p=bt709");
                partes.Add("tonemap=tonemap=hable:desat=0");
                partes.Add("zscale=t=bt709:m=bt709:r=tv");
            }
            partes.Add("format=yuv420p");
            return string.Join(",", partes);
        }

        /// <summary>El primer codificador HEVC que funciona en este ordenador (la tarjeta gráfica antes que el procesador).</summary>
        string[] ElegirCodificador()
        {
            foreach (string[] c in Codificadores)
            {
                var prueba = new List<string> { "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=s=640x360:d=0.5", "-vf", "format=yuv420p" };
                prueba.AddRange(c);
                prueba.AddRange(new[] { "-f", "null", "-" });
                try
                {
                    var psi = new ProcessStartInfo(conversor.Ffmpeg, string.Join(" ", prueba.ConvertAll(Conversor.Citar)))
                    { UseShellExecute = false, CreateNoWindow = true, RedirectStandardError = true, RedirectStandardOutput = true };
                    using (var p = Process.Start(psi))
                    {
                        p.StandardOutput.ReadToEnd();
                        p.StandardError.ReadToEnd();
                        if (!p.WaitForExit(60000)) { try { p.Kill(); } catch (Exception) { } continue; }
                        if (p.ExitCode == 0)
                        {
                            Registro.Anotar("Copias para descargar con " + c[1]);
                            return c;
                        }
                    }
                }
                catch (Exception) { }
            }
            return Codificadores[Codificadores.Length - 1];
        }

        void Matar(Trabajo t)
        {
            t.Cancelado = true;
            try { if (t.Proceso != null && !t.Proceso.HasExited) t.Proceso.Kill(); } catch (Exception) { }
        }

        static void BorrarSiExiste(string ruta)
        {
            try { if (File.Exists(ruta)) File.Delete(ruta); } catch (Exception) { }
        }

        /// <summary>Fuera las copias que nadie ha pedido en 7 días y, si la carpeta pasa del tope, las más viejas.</summary>
        void Limpiar()
        {
            try
            {
                if (!Directory.Exists(carpeta)) return;
                string enCurso;
                lock (cerrojo) enCurso = actual != null ? actual.Final + ".part" : null;
                var copias = new List<FileInfo>();
                foreach (var f in new DirectoryInfo(carpeta).GetFiles())
                {
                    if (string.Equals(f.FullName, enCurso, StringComparison.OrdinalIgnoreCase)) continue;
                    if (f.Name.EndsWith(".part", StringComparison.OrdinalIgnoreCase)
                        || f.LastWriteTimeUtc < DateTime.UtcNow.AddDays(-DIAS_GUARDADA)) { BorrarSiExiste(f.FullName); continue; }
                    copias.Add(f);
                }
                copias.Sort((a, b) => b.LastWriteTimeUtc.CompareTo(a.LastWriteTimeUtc));
                long total = 0;
                foreach (var f in copias)
                {
                    total += f.Length;
                    if (total > TOPE_CARPETA) BorrarSiExiste(f.FullName);
                }
            }
            catch (Exception e) { Registro.Error("Limpiando copias para descargar", e); }
        }
    }
}
