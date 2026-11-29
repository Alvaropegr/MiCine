using System;
using System.IO;
using System.Runtime.InteropServices;

namespace MiCine
{
    /// <summary>
    /// Vídeos que aún se están descargando. uTorrent (y casi todos los programas de torrents) crean el archivo
    /// «disperso» con su tamaño final y lo van rellenando a trozos: lo que de verdad ocupa en el disco es menos
    /// de lo que mide. Un archivo así no se puede ver todavía (le faltan trozos por todo el vídeo).
    /// Si el programa reserva el espacio entero al empezar, no hay forma de saberlo y sale como uno más.
    /// </summary>
    public static class Incompletos
    {
        const long MARGEN = 1024 * 1024; // lo que falte por debajo de 1 MB es redondeo del disco

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern uint GetCompressedFileSizeW(string nombre, out uint alto);

        /// <summary>Porcentaje descargado (0-99) o null si está completo (o no se puede saber).</summary>
        public static int? Porcentaje(FileInfo fi)
        {
            try
            {
                FileAttributes atributos = fi.Attributes;
                if ((atributos & FileAttributes.SparseFile) == 0 || (atributos & FileAttributes.Compressed) != 0) return null;
                long tamano = fi.Length;
                if (tamano < MARGEN) return null;
                uint alto;
                uint bajo = GetCompressedFileSizeW(fi.FullName, out alto);
                if (bajo == 0xFFFFFFFF && Marshal.GetLastWin32Error() != 0) return null;
                long enDisco = ((long)alto << 32) | bajo;
                if (tamano - enDisco < MARGEN) return null;
                return (int)Math.Min(99, enDisco * 100 / tamano);
            }
            catch (Exception) { return null; }
        }

        public static int? Porcentaje(string ruta)
        {
            try { return Porcentaje(new FileInfo(ruta)); }
            catch (Exception) { return null; }
        }

        /// <summary>«Aún se está descargando (35 %)»: lo que se dice al intentar verlo.</summary>
        public static string Aviso(int porcentaje)
        {
            return "Aún se está descargando (" + porcentaje + " %). Podrás verla cuando termine.";
        }
    }
}
