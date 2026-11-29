using System;
using System.Collections.Generic;

namespace MiCine
{
    /// <summary>
    /// Entrar en una tele sin teclear la contraseña (las Samsung antiguas no tienen teclado en pantalla):
    /// la tele pide un código de 6 cifras y lo enseña; quien ya ha entrado en la web (en el móvil o el
    /// ordenador) lo escribe en «Vincular una tele» y la tele queda dentro con su usuario.
    /// Los códigos viven solo en memoria y caducan a los 10 minutos. Igual que en servidor.py.
    /// </summary>
    public sealed class Vinculos
    {
        public const int DURACION = 600;
        const int MAXIMO = 20; // códigos pendientes a la vez (los más viejos se descartan)

        sealed class Pendiente
        {
            public string Codigo, Secreto, Usuario, Ip;
            public double Caduca;
        }

        readonly List<Pendiente> lista = new List<Pendiente>();
        readonly object cerrojo = new object();

        void Limpiar()
        {
            double ahora = Py.Ahora();
            lista.RemoveAll(delegate (Pendiente p) { return p.Caduca <= ahora; });
        }

        static string Cifras()
        {
            byte[] b = Cripto.Aleatorio(4);
            uint n = BitConverter.ToUInt32(b, 0) % 1000000u;
            return n.ToString("000000", Py.Inv);
        }

        /// <summary>Un código nuevo para la tele: {codigo, secreto, segundos}. Con el secreto pregunta si ya está.</summary>
        public Objeto Pedir(string ip)
        {
            lock (cerrojo)
            {
                Limpiar();
                while (lista.Count >= MAXIMO) lista.RemoveAt(0);
                string codigo;
                do codigo = Cifras(); while (lista.Exists(delegate (Pendiente p) { return p.Codigo == codigo; }));
                var nuevo = new Pendiente { Codigo = codigo, Secreto = Cripto.TokenUrlSafe(32), Ip = ip, Caduca = Py.Ahora() + DURACION };
                lista.Add(nuevo);
                return new Objeto { { "codigo", codigo }, { "secreto", nuevo.Secreto }, { "segundos", (long)DURACION } };
            }
        }

        /// <summary>Quien ya ha entrado escribe el código: la tele queda con su usuario. Devuelve la IP de la tele o null.</summary>
        public string Aprobar(string codigo, string usuario)
        {
            codigo = (codigo ?? "").Replace(" ", "").Replace("-", "");
            lock (cerrojo)
            {
                Limpiar();
                Pendiente p = lista.Find(delegate (Pendiente x) { return x.Codigo == codigo && x.Usuario == null; });
                if (p == null) return null;
                p.Usuario = usuario;
                return p.Ip;
            }
        }

        /// <summary>Lo que pregunta la tele: null si el código no existe o ha caducado; "" si aún espera;
        /// el usuario si ya lo han aprobado (y entonces el código se borra: solo vale una vez).</summary>
        public string Estado(string secreto)
        {
            if (string.IsNullOrEmpty(secreto)) return null;
            lock (cerrojo)
            {
                Limpiar();
                Pendiente p = lista.Find(delegate (Pendiente x) { return Cripto.Iguales(x.Secreto, secreto); });
                if (p == null) return null;
                if (p.Usuario == null) return "";
                lista.Remove(p);
                return p.Usuario;
            }
        }
    }
}
