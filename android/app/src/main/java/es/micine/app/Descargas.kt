package es.micine.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class SubtituloLocal(val etiqueta: String, val archivo: String)

/**
 * Una película (o episodio) guardada en el móvil o la tablet. De los episodios se guarda también la serie, la
 * temporada y el número: así sin conexión se sigue viendo de qué serie es y cuál va después.
 * Mientras MiCine prepara la copia ligera ([preparando]) aún no hay descarga en el sistema ([idSistema] = -1):
 * se guarda [url] (el enlace firmado del vídeo) para pedirla cuando esté lista. [comprimida]: es esa copia.
 */
data class Descarga(
    val ruta: String,
    val titulo: String,
    val idSistema: Long,
    val archivo: String,
    val poster: String?,
    val subtitulos: List<SubtituloLocal>,
    val tamano: Long,
    val obra: String? = null,
    val serie: String? = null,
    val temporada: Int? = null,
    val episodio: Int? = null,
    val nombreEpisodio: String? = null,
    val version: String? = null,
    val preparando: Boolean = false,
    val url: String? = null,
    val comprimida: Boolean = false,
) {
    /** «T1·E2 · El gato está en la bolsa» si es un episodio. */
    val detalleEpisodio: String?
        get() = if (serie == null || episodio == null) null
        else listOfNotNull(etiquetaEpisodio(temporada ?: 1, episodio), nombreEpisodio).joinToString(" · ")

    fun aJson(): JSONObject = JSONObject()
        .put("ruta", ruta).put("titulo", titulo).put("id", idSistema).put("archivo", archivo)
        .put("poster", poster ?: JSONObject.NULL).put("tamano", tamano)
        .put("subtitulos", JSONArray(subtitulos.map { JSONObject().put("etiqueta", it.etiqueta).put("archivo", it.archivo) }))
        .put("obra", obra ?: JSONObject.NULL).put("serie", serie ?: JSONObject.NULL)
        .put("temporada", temporada ?: JSONObject.NULL).put("episodio", episodio ?: JSONObject.NULL)
        .put("nombre_episodio", nombreEpisodio ?: JSONObject.NULL).put("version", version ?: JSONObject.NULL)
        .put("preparando", preparando).put("url", url ?: JSONObject.NULL).put("comprimida", comprimida)

    companion object {
        fun desdeJson(o: JSONObject) = Descarga(
            ruta = o.getString("ruta"),
            titulo = o.getString("titulo"),
            idSistema = o.getLong("id"),
            archivo = o.getString("archivo"),
            poster = o.textoONulo("poster"),
            subtitulos = o.optJSONArray("subtitulos").objetos().map { SubtituloLocal(it.getString("etiqueta"), it.getString("archivo")) },
            tamano = o.optLong("tamano"),
            obra = o.textoONulo("obra"),
            serie = o.textoONulo("serie"),
            temporada = o.enteroONulo("temporada"),
            episodio = o.enteroONulo("episodio"),
            nombreEpisodio = o.textoONulo("nombre_episodio"),
            version = o.textoONulo("version"),
            preparando = o.optBoolean("preparando"),
            url = o.textoONulo("url"),
            comprimida = o.optBoolean("comprimida"),
        )
    }
}

/** PREPARANDO: MiCine está haciendo la copia ligera; aún no ha empezado a bajar. */
enum class EstadoDescarga { PREPARANDO, EN_COLA, DESCARGANDO, PAUSADA, COMPLETA, FALLIDA }

data class InfoDescarga(val estado: EstadoDescarga, val bajado: Long, val total: Long, val motivo: String? = null) {
    val activa: Boolean
        get() = estado == EstadoDescarga.PREPARANDO || estado == EstadoDescarga.EN_COLA ||
            estado == EstadoDescarga.DESCARGANDO || estado == EstadoDescarga.PAUSADA
    val fraccion: Float get() = if (total > 0) (bajado.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/**
 * Películas guardadas en el móvil o la tablet para verlas sin conexión, como en Netflix.
 * Si la película pasa de 1080p o pesa mucho, primero MiCine prepara una copia ligera (HEVC, 1080p) y la app
 * la va preguntando hasta que está lista ([vigilar]). El vídeo lo baja el gestor de descargas de Android (sigue
 * aunque cierres la app, reintenta si se corta y avisa al terminar); la carátula y los subtítulos los baja la app.
 * Todo se guarda en la carpeta privada de la app: se borra al desinstalarla.
 */
class Descargas(context: Context) {
    private val contexto = context.applicationContext
    private val gestor: DownloadManager? = ContextCompat.getSystemService(contexto, DownloadManager::class.java)
    private val indice = File(contexto.filesDir, "descargas.json")

    fun todas(): List<Descarga> = runCatching {
        JSONArray(indice.readText()).let { lista -> (0 until lista.length()).map { Descarga.desdeJson(lista.getJSONObject(it)) } }
    }.getOrDefault(emptyList())

    fun de(ruta: String): Descarga? = todas().firstOrNull { it.ruta == ruta }

    private fun guardar(lista: List<Descarga>) {
        val temporal = File(indice.path + ".tmp")
        temporal.writeText(JSONArray(lista.map { it.aJson() }).toString())
        temporal.renameTo(indice)
    }

    /** Leer, cambiar y guardar la lista sin pisarse (la vigilancia de copias trabaja en otro hilo). */
    private fun cambiarLista(cambio: (List<Descarga>) -> List<Descarga>) = synchronized(CERROJO) {
        guardar(cambio(todas()))
    }

    private fun carpetaExtras(ruta: String) = File(contexto.filesDir, "descargas/${huella(ruta)}")

    fun espacioLibre(): Long = contexto.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.usableSpace ?: 0L

    /**
     * Empieza a bajar la película según [plan] (lo que dijo MiCine): el original, la copia ligera ya lista o, si
     * aún la está preparando, se apunta y se baja sola cuando esté. Si ya había una descarga, la sustituye.
     * [obra]: la serie, si es un episodio.
     */
    fun iniciar(api: Api, pelicula: Pelicula, obra: Obra? = null, plan: PlanDescarga = PlanDescarga(PlanDescarga.ORIGINAL)): Descarga {
        val sistema = gestor ?: throw ErrorApi("Este aparato no permite descargar películas")
        de(pelicula.ruta)?.let { borrar(it, avisarAMiCine = false) }
        val ligera = plan.ligera
        val preparando = ligera && plan.estado != PlanDescarga.LISTA
        val nombre = nombreArchivo(pelicula.ruta, ligera)
        val carpeta = carpetaVideos()
        File(carpeta, nombre).delete()
        val id = if (preparando) SIN_DESCARGA else sistema.enqueue(peticion(api, pelicula.titulo, pelicula.url, ligera, nombre))

        val extras = carpetaExtras(pelicula.ruta).apply { mkdirs() }
        val subtitulos = pelicula.subtitulos.mapIndexed { i, s ->
            val ext = s.url.substringBefore('?').substringAfterLast('.', "srt")
            SubtituloLocal(s.etiqueta, File(extras, "subtitulo$i.$ext").path)
        }
        val descarga = Descarga(
            ruta = pelicula.ruta,
            titulo = pelicula.titulo,
            idSistema = id,
            archivo = File(carpeta, nombre).path,
            poster = pelicula.poster?.let { File(extras, "poster").path },
            subtitulos = subtitulos,
            tamano = if (plan.estado == PlanDescarga.LISTA) plan.tamano else pelicula.tamano,
            obra = pelicula.obra,
            serie = obra?.takeIf { pelicula.esEpisodio }?.titulo,
            temporada = pelicula.temporada,
            episodio = pelicula.episodio,
            nombreEpisodio = pelicula.nombreEpisodio,
            version = pelicula.version,
            preparando = preparando,
            url = pelicula.url,
            comprimida = ligera,
        )
        cambiarLista { lista -> lista.filter { it.ruta != descarga.ruta } + descarga }
        if (preparando) {
            avances[descarga.ruta] = Avance(plan.progreso, textoPreparando(plan))
            vigilar(api)
        }

        // Carátula y subtítulos: archivos pequeños, se bajan directamente.
        ambitoApp.launch {
            pelicula.poster?.let { url ->
                val enCache = Imagenes.archivoEnCache(contexto, api.absoluta(url))
                if (enCache.exists()) enCache.copyTo(File(descarga.poster!!), overwrite = true)
                else bajar(api.absoluta(url), File(descarga.poster!!))
            }
            pelicula.subtitulos.forEachIndexed { i, s ->
                bajar(api.absoluta(s.url) + "&original=1", File(subtitulos[i].archivo))
            }
        }
        return descarga
    }

    private fun carpetaVideos(): File = contexto.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
        ?: throw ErrorApi("El almacenamiento ${delAparato(contexto)} no está disponible")

    /** La copia ligera es siempre MKV; el original conserva su extensión. */
    private fun nombreArchivo(ruta: String, ligera: Boolean): String {
        val extension = if (ligera) "mkv" else ruta.substringAfterLast('.', "").lowercase().ifEmpty { "mp4" }
        return "${huella(ruta)}.$extension"
    }

    private fun peticion(api: Api, titulo: String, url: String, ligera: Boolean, nombre: String): DownloadManager.Request =
        DownloadManager.Request(Uri.parse(api.absoluta(url) + if (ligera) "&comprimida=1" else ""))
            .setTitle(titulo)
            .setDescription("MiCine")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(contexto, Environment.DIRECTORY_MOVIES, nombre)

    /**
     * Pregunta a MiCine por las copias que está preparando y, según van estando, las empieza a bajar. Una sola
     * vigilancia a la vez; termina cuando no queda ninguna (se vuelve a llamar al abrir la app).
     */
    fun vigilar(api: Api) {
        synchronized(CERROJO) {
            if (vigilancia?.isActive == true) return
            if (todas().none { it.preparando }) return
            vigilancia = ambitoApp.launch {
                while (true) {
                    val pendientes = todas().filter { it.preparando }
                    if (pendientes.isEmpty()) break
                    // Un fallo raro (sin espacio, el sistema rechaza la descarga…) no debe cerrar la app: se reintenta.
                    pendientes.forEach { d -> runCatching { revisar(api, d) } }
                    delay(CADA_CUANTO)
                }
            }
        }
    }

    private suspend fun revisar(api: Api, d: Descarga) {
        if (de(d.ruta)?.preparando != true) return // se canceló mientras tanto
        val plan = try {
            api.planDescarga(d.ruta, empezar = true)
        } catch (e: ErrorApi) {
            val fallo = e.codigo == 404
            val texto = if (fallo) "La película ya no está en MiCine" else "Esperando conexión con MiCine"
            avances[d.ruta] = Avance(avances[d.ruta]?.fraccion ?: 0f, texto, fallo)
            return
        }
        when (plan.estado) {
            PlanDescarga.LISTA -> encolar(api, d, ligera = true, tamano = plan.tamano)
            PlanDescarga.ORIGINAL -> encolar(api, d, ligera = false, tamano = d.tamano) // la copia no compensaba
            else -> avances[d.ruta] = Avance(plan.progreso, textoPreparando(plan))
        }
    }

    /** La copia ya está (o no hacía falta): ahora sí, al gestor de descargas. */
    private fun encolar(api: Api, d: Descarga, ligera: Boolean, tamano: Long) {
        val sistema = gestor ?: return
        val url = d.url ?: return
        cambiarLista { lista ->
            val actual = lista.firstOrNull { it.ruta == d.ruta && it.preparando } ?: return@cambiarLista lista
            val nombre = nombreArchivo(d.ruta, ligera)
            val archivo = File(carpetaVideos(), nombre).apply { delete() }
            val id = sistema.enqueue(peticion(api, d.titulo, url, ligera, nombre))
            lista.map {
                if (it === actual) it.copy(idSistema = id, archivo = archivo.path, tamano = tamano, preparando = false, comprimida = ligera)
                else it
            }
        }
        avances.remove(d.ruta)
    }

    private fun textoPreparando(plan: PlanDescarga): String = when {
        plan.estado == PlanDescarga.PREPARANDO && plan.delante > 0 ->
            "MiCine la preparará en cuanto acabe ${if (plan.delante == 1) "otra" else "otras ${plan.delante}"}"
        plan.estado == PlanDescarga.PREPARANDO && plan.progreso > 0 -> buildString {
            append("Preparando en MiCine ${(plan.progreso * 100).toInt()} %")
            plan.faltan?.takeIf { it > 0 }?.let { append(" · faltan ${duracionAproximada(it)}") }
        }
        else -> "Preparando en MiCine"
    }

    private fun bajar(url: String, destino: File) {
        runCatching {
            val conexion = URL(url).openConnection() as HttpURLConnection
            try {
                conexion.connectTimeout = 6000
                conexion.readTimeout = 20000
                if (conexion.responseCode == 200) conexion.inputStream.use { entrada -> destino.outputStream().use { entrada.copyTo(it) } }
            } finally {
                conexion.disconnect()
            }
        }
    }

    fun info(descarga: Descarga): InfoDescarga {
        if (descarga.preparando) {
            val a = avances[descarga.ruta] ?: Avance(0f, "Preparando en MiCine")
            val estado = if (a.fallo) EstadoDescarga.FALLIDA else EstadoDescarga.PREPARANDO
            return InfoDescarga(estado, (a.fraccion * 1000).toLong(), 1000, a.texto)
        }
        gestor?.query(DownloadManager.Query().setFilterById(descarga.idSistema))?.use { c ->
            if (c.moveToFirst()) {
                val estado = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val motivo = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                val bajado = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).takeIf { it > 0 } ?: descarga.tamano
                return when (estado) {
                    DownloadManager.STATUS_SUCCESSFUL -> InfoDescarga(EstadoDescarga.COMPLETA, total, total)
                    DownloadManager.STATUS_RUNNING -> InfoDescarga(EstadoDescarga.DESCARGANDO, bajado, total)
                    DownloadManager.STATUS_PENDING -> InfoDescarga(EstadoDescarga.EN_COLA, bajado, total, "En cola")
                    DownloadManager.STATUS_PAUSED -> InfoDescarga(EstadoDescarga.PAUSADA, bajado, total, motivoPausa(motivo))
                    else -> InfoDescarga(EstadoDescarga.FALLIDA, bajado, total, motivoFallo(motivo))
                }
            }
        }
        // El sistema ya no la recuerda (se limpió su lista): vale si el archivo sigue ahí.
        return if (File(descarga.archivo).exists()) InfoDescarga(EstadoDescarga.COMPLETA, descarga.tamano, descarga.tamano)
        else InfoDescarga(EstadoDescarga.FALLIDA, 0, descarga.tamano, "El archivo ya no está en ${elAparato(contexto)}")
    }

    fun completa(descarga: Descarga): Boolean = info(descarga).estado == EstadoDescarga.COMPLETA && File(descarga.archivo).exists()

    /** Rutas de lo que ya se puede ver sin conexión. */
    fun rutasCompletas(): Set<String> = todas().filter { completa(it) }.map { it.ruta }.toSet()

    /**
     * Quita la descarga (o la cancela si aún no había terminado) y libera el espacio. Si MiCine aún preparaba la
     * copia, [api] le avisa de que ya no hace falta.
     */
    fun borrar(descarga: Descarga, api: Api? = null, avisarAMiCine: Boolean = true) {
        if (descarga.idSistema != SIN_DESCARGA) runCatching { gestor?.remove(descarga.idSistema) }
        File(descarga.archivo).delete()
        carpetaExtras(descarga.ruta).deleteRecursively()
        cambiarLista { lista -> lista.filter { it.ruta != descarga.ruta } }
        avances.remove(descarga.ruta)
        if (descarga.preparando && avisarAMiCine && api != null) {
            ambitoApp.launch { runCatching { api.cancelarPreparacion(descarga.ruta) } }
        }
    }

    private fun motivoPausa(motivo: Int) = when (motivo) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Esperando conexión con MiCine"
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Esperando Wi-Fi"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Se cortó; reintentando…"
        else -> "En pausa"
    }

    private fun motivoFallo(motivo: Int) = when (motivo) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "No queda espacio en ${elAparato(contexto)}"
        DownloadManager.ERROR_CANNOT_RESUME, DownloadManager.ERROR_HTTP_DATA_ERROR -> "Se cortó la conexión. Toca para reintentar."
        401, 403 -> "El enlace caducó. Toca para reintentar."
        404 -> "La película ya no está en MiCine"
        else -> "No se pudo descargar. Toca para reintentar."
    }

    /** Por dónde va MiCine con la copia de una película (solo mientras la app está abierta). */
    private data class Avance(val fraccion: Float, val texto: String, val fallo: Boolean = false)

    companion object {
        private const val SIN_DESCARGA = -1L
        private const val CADA_CUANTO = 4000L
        private val CERROJO = Any()
        private val avances = ConcurrentHashMap<String, Avance>()

        @Volatile
        private var vigilancia: Job? = null
    }
}

/** «3 min», «1 h 20 min»: lo que le falta a MiCine para tener lista la copia. */
fun duracionAproximada(segundos: Long): String {
    val minutos = ((segundos + 59) / 60).coerceAtLeast(1)
    return if (minutos < 60) "$minutos min" else "${minutos / 60} h" + if (minutos % 60 > 0) " ${minutos % 60} min" else ""
}
