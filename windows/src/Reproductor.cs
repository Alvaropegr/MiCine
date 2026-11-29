using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using Microsoft.Win32;

namespace MiCine
{
    /// <summary>
    /// «Ver películas»: MiCine en su propia ventana, como una aplicación (sin barra de direcciones ni
    /// pestañas), con el Edge o el Chrome del ordenador en modo aplicación. Usa el perfil de siempre de ese
    /// navegador (uno nuevo se conectaría solo a la cuenta y abriría las páginas de bienvenida de sus
    /// extensiones), así que la sesión de MiCine es la misma que en el navegador.
    /// Cerrar esa ventana no apaga MiCine: el servidor sigue en la bandeja para la tele, el móvil o
    /// para verlo desde fuera de casa.
    /// </summary>
    public static class Reproductor
    {
        /// <summary>Edge o Chrome; primero el que esté como navegador predeterminado (null si no hay ninguno).</summary>
        public static string Navegador()
        {
            var orden = new List<string> { "msedge.exe", "chrome.exe" };
            try
            {
                using (var clave = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\Shell\Associations\UrlAssociations\http\UserChoice"))
                {
                    string progId = clave != null ? clave.GetValue("ProgId") as string ?? "" : "";
                    if (progId.StartsWith("ChromeHTML", StringComparison.OrdinalIgnoreCase)) orden.Reverse();
                }
            }
            catch (Exception) { }
            foreach (string exe in orden)
            {
                string ruta = Buscar(exe);
                if (ruta != null) return ruta;
            }
            return null;
        }

        static string Buscar(string exe)
        {
            foreach (var raiz in new[] { Registry.CurrentUser, Registry.LocalMachine })
            {
                try
                {
                    using (var clave = raiz.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\" + exe))
                    {
                        string ruta = clave != null ? clave.GetValue(null) as string : null;
                        if (!string.IsNullOrEmpty(ruta) && File.Exists(ruta.Trim('"'))) return ruta.Trim('"');
                    }
                }
                catch (Exception) { }
            }
            string carpeta = exe == "msedge.exe" ? @"Microsoft\Edge\Application" : @"Google\Chrome\Application";
            foreach (string variable in new[] { "ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA" })
            {
                string b = Environment.GetEnvironmentVariable(variable);
                if (string.IsNullOrEmpty(b)) continue;
                string ruta = Path.Combine(b, carpeta, exe);
                if (File.Exists(ruta)) return ruta;
            }
            return null;
        }

        /// <summary>Abre la ventana del reproductor; sin Edge ni Chrome, el navegador de siempre.</summary>
        public static void Abrir(string url)
        {
            string navegador = Navegador();
            if (navegador == null) { Process.Start(url); return; }
            Process.Start(new ProcessStartInfo(navegador, "--app=\"" + url + "\" --window-size=1280,780") { UseShellExecute = false });
        }
    }
}
