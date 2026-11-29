using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Text;

namespace MiCine
{
    /// <summary>
    /// La app para las Samsung de 2011-2014 (sistema «Orsay», como la UE40H5570). Se instala con el modo
    /// desarrollador de la tele: con la cuenta «develop», «IP Setting» = la IP de este ordenador y
    /// «Start User App Sync». La tele pide entonces http://IP/widgetlist.xml (siempre al puerto 80) y
    /// descarga el paquete que ahí se indica.
    /// compilar.ps1 mete en el .exe los archivos de la carpeta orsay\ y los de la app de Tizen que comparten
    /// (recursos «orsay/...»); el paquete se arma al pedirlo, con la dirección de MiCine dentro.
    /// </summary>
    public static class Orsay
    {
        public const string PREFIJO = "orsay/";
        public const string LISTA = "/widgetlist.xml";
        public const string PAQUETE = "/Widget/MiCine.zip";
        public const int PUERTO = 80;

        static readonly SortedDictionary<string, byte[]> archivos = new SortedDictionary<string, byte[]>(StringComparer.Ordinal);
        static readonly object cerrojo = new object();
        static string ultimoServidor;
        static byte[] ultimoPaquete;

        static Orsay()
        {
            var ensamblado = Assembly.GetExecutingAssembly();
            foreach (string nombre in ensamblado.GetManifestResourceNames())
            {
                if (!nombre.StartsWith(PREFIJO, StringComparison.Ordinal)) continue;
                using (var s = ensamblado.GetManifestResourceStream(nombre))
                using (var m = new MemoryStream())
                {
                    s.CopyTo(m);
                    archivos[nombre.Substring(PREFIJO.Length)] = m.ToArray();
                }
            }
        }

        public static bool Hay { get { return archivos.ContainsKey("config.xml"); } }

        /// <summary>El paquete .zip de la app, con js/servidor.js apuntando a este MiCine.</summary>
        public static byte[] Paquete(string servidor)
        {
            lock (cerrojo)
            {
                if (ultimoServidor == servidor) return ultimoPaquete;
                var fecha = new DateTimeOffset(2026, 1, 1, 0, 0, 0, TimeSpan.Zero); // siempre igual: mismo tamaño en la lista
                using (var m = new MemoryStream())
                {
                    using (var zip = new ZipArchive(m, ZipArchiveMode.Create, true))
                    {
                        var todos = new SortedDictionary<string, byte[]>(archivos, StringComparer.Ordinal);
                        todos["js/servidor.js"] = Encoding.UTF8.GetBytes(
                            "/* Lo escribe MiCine al instalar la app: dónde está el servidor. */\nvar MC_SERVIDOR = '" + servidor + "';\n");
                        foreach (var kv in todos)
                        {
                            var entrada = zip.CreateEntry(kv.Key, CompressionLevel.Optimal);
                            entrada.LastWriteTime = fecha;
                            using (var s = entrada.Open()) s.Write(kv.Value, 0, kv.Value.Length);
                        }
                    }
                    ultimoServidor = servidor;
                    ultimoPaquete = m.ToArray();
                    return ultimoPaquete;
                }
            }
        }

        /// <summary>widgetlist.xml: la lista de apps que la tele instala al sincronizar.</summary>
        public static byte[] Lista(string ipLocal, int puertoLocal, int puertoMiCine)
        {
            string servidor = "http://" + ipLocal + ":" + puertoMiCine;
            int tamano = Paquete(servidor).Length;
            string descarga = "http://" + ipLocal + (puertoLocal == 80 ? "" : ":" + puertoLocal) + PAQUETE;
            string xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<rsp stat=\"ok\">\n<list>\n" +
                "<widget id=\"MiCine\">\n<title>MiCine</title>\n<compression size=\"" + tamano + "\" type=\"zip\"/>\n" +
                "<description>Tus películas y series de MiCine</description>\n<download>" + descarga + "</download>\n" +
                "</widget>\n</list>\n</rsp>\n";
            return Encoding.UTF8.GetBytes(xml);
        }
    }
}
