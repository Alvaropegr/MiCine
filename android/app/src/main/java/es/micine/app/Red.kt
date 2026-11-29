package es.micine.app

import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * La red de casa donde buscar MiCine: «192.168.1.» más el último número de su dirección de antes y el puerto.
 * Lógica pura (sin Android): se prueba con JUnit en app/src/test.
 */
data class RedDeCasa(val prefijo: String, val ultimo: Int, val puerto: Int) {

    /** Las 254 direcciones de la red, primero las más parecidas a la de antes (el router suele dar una cercana). */
    fun candidatas(): List<String> = (1..254).sortedBy { abs(it - ultimo) }.map { "http://$prefijo$it:$puerto" }

    companion object {
        private val IPV4 = Regex("""^http://(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?::(\d{1,5}))?$""")

        /**
         * Solo las direcciones de casa por http (10.x.x.x, 192.168.x.x y 172.16-31.x.x): en las demás
         * (un túnel https, un nombre…) no tiene sentido buscar. [base] ya normalizada («http://192.168.1.23:8080»).
         */
        fun de(base: String): RedDeCasa? {
            val m = IPV4.matchEntire(base) ?: return null
            val n = m.groupValues.subList(1, 5).map { it.toInt() }
            if (n.any { it > 255 }) return null
            val casa = n[0] == 10 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] in 16..31)
            if (!casa) return null
            return RedDeCasa("${n[0]}.${n[1]}.${n[2]}.", n[3], m.groupValues[5].toIntOrNull() ?: 8080)
        }
    }
}

/**
 * MiCine no contesta en la dirección guardada: si es una de casa, se busca en la red (el router puede haber dado
 * otra dirección al ordenador al reiniciarse), como hace la app de la tele Samsung. Una sola búsqueda a la vez
 * (las demás peticiones esperan a esa) y, tras una que no encuentra nada, no se repite hasta pasado un minuto.
 */
object Reencuentro {
    private const val SIMULTANEAS = 32
    private const val ESPERA_TRAS_FALLO = 60_000L

    private val cerrojo = Any()
    private var busqueda: Deferred<String?>? = null
    private var sinBuscarHasta = 0L

    /** La última mudanza (dirección de antes → nueva): lo que aún pida a la de antes va directo a la nueva. */
    private var mudanza: Pair<String, String>? = null

    /**
     * La dirección donde contesta ahora MiCine («http://192.168.1.20:8080»), o null si no aparece o no se puede
     * buscar. Si es otra, se guarda en [sesion] y se avisa («MiCine está ahora en…»), una sola vez.
     */
    suspend fun buscar(anterior: String, sesion: Sesion): String? {
        val red = RedDeCasa.de(anterior) ?: return null
        val trabajo = synchronized(cerrojo) {
            mudanza?.let { (antes, ahora) -> if (antes == anterior) return ahora }
            busqueda?.takeIf { it.isActive } ?: run {
                if (SystemClock.elapsedRealtime() < sinBuscarHasta) return null
                sesion.avisar("Buscando MiCine en la red de casa…")
                // En el ámbito de la app: termina (y guarda lo encontrado) aunque se cierre la pantalla que preguntó.
                ambitoApp.async { explorar(red, anterior, sesion) }.also { busqueda = it }
            }
        }
        return trabajo.await()
    }

    private suspend fun explorar(red: RedDeCasa, anterior: String, sesion: Sesion): String? {
        val hallada = runCatching { probar(red.candidatas()) }.getOrNull()
        // Si contesta en la misma dirección (el ordenador acababa de encenderse), no ha cambiado nada.
        val nueva = hallada?.takeIf { it != anterior }
        synchronized(cerrojo) {
            if (hallada == null) sinBuscarHasta = SystemClock.elapsedRealtime() + ESPERA_TRAS_FALLO
            if (nueva != null) mudanza = anterior to nueva
        }
        if (nueva != null) {
            sesion.mudarServidor(anterior, nueva)
            sesion.avisar("MiCine está ahora en ${nueva.removePrefix("http://")}")
        }
        return hallada
    }

    /** Prueba las direcciones de [SIMULTANEAS] en [SIMULTANEAS], en orden; la primera que es MiCine gana. */
    private suspend fun probar(direcciones: List<String>): String? {
        val cola = ConcurrentLinkedQueue(direcciones)
        val hallada = CompletableDeferred<String?>()
        val quedan = AtomicInteger(SIMULTANEAS)
        repeat(SIMULTANEAS) {
            ambitoApp.launch {
                while (!hallada.isCompleted) {
                    val url = cola.poll() ?: break
                    if (esMiCine(url)) hallada.complete(url)
                }
                if (quedan.decrementAndGet() == 0) hallada.complete(null)
            }
        }
        return hallada.await()
    }

    /** Es MiCine si /api/estado contesta 200 con un JSON que dice si está «configurado» (verdadero o falso). */
    private fun esMiCine(url: String): Boolean = try {
        val conexion = URL("$url/api/estado").openConnection() as HttpURLConnection
        try {
            conexion.connectTimeout = 1000
            conexion.readTimeout = 1500
            conexion.instanceFollowRedirects = false
            conexion.setRequestProperty("Accept", "application/json")
            conexion.responseCode == 200 && JSONObject(leerPrincipio(conexion.inputStream)).opt("configurado") is Boolean
        } finally {
            conexion.disconnect()
        }
    } catch (e: Exception) {
        false // nadie en esa dirección, u otro aparato que no es MiCine
    }

    /** Como mucho los primeros 16 KB: la respuesta de MiCine es corta y otro aparato podría mandar cualquier cosa. */
    private fun leerPrincipio(entrada: InputStream, maximo: Int = 16_384): String = entrada.use {
        val bytes = ByteArrayOutputStream()
        val trozo = ByteArray(4096)
        while (bytes.size() < maximo) {
            val n = it.read(trozo)
            if (n < 0) break
            bytes.write(trozo, 0, n)
        }
        bytes.toString("UTF-8")
    }
}
