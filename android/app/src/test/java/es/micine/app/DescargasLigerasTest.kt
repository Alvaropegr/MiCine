package es.micine.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pruebas de la 1.4.1 (sin Android): lo que contesta MiCine antes de descargar y las descargas guardadas. */
class DescargasLigerasTest {

    // Respuestas tal cual las da MiCine.exe (copiadas de una prueba real con la copia de pruebas).

    @Test
    fun originalCuandoYaEsLigera() {
        val plan = PlanDescarga.desdeJson(JSONObject("""{"estado":"original"}"""))
        assertEquals(PlanDescarga.ORIGINAL, plan.estado)
        assertFalse(plan.ligera)
        assertNull(plan.aviso)
    }

    @Test
    fun comprimirTraeLoQueOcupara() {
        val plan = PlanDescarga.desdeJson(JSONObject("""{"estado":"comprimir","estimado":5740982,"motivo":"más de 1080p"}"""))
        assertTrue(plan.ligera)
        assertEquals(5740982L, plan.estimado)
    }

    @Test
    fun preparandoConProgresoYTiempo() {
        val plan = PlanDescarga.desdeJson(JSONObject("""{"estado":"preparando","progreso":0.128,"delante":0,"faltan":39}"""))
        assertEquals(PlanDescarga.PREPARANDO, plan.estado)
        assertEquals(0.128f, plan.progreso, 0.0001f)
        assertEquals(39L, plan.faltan)
        assertEquals(0, plan.delante)
        // Recién puesta en cola aún no sabe cuánto falta.
        assertNull(PlanDescarga.desdeJson(JSONObject("""{"estado":"preparando","progreso":0.0,"delante":2}""")).faltan)
    }

    @Test
    fun listaConSuTamano() {
        val plan = PlanDescarga.desdeJson(JSONObject("""{"estado":"lista","tamano":10422306,"extension":"mkv","motivo":"más de 1080p"}"""))
        assertEquals(PlanDescarga.LISTA, plan.estado)
        assertEquals(10422306L, plan.tamano)
        assertTrue(plan.ligera)
    }

    @Test
    fun originalConAvisoSiNoSePudoPreparar() {
        val plan = PlanDescarga.desdeJson(JSONObject("""{"estado":"original","aviso":"Sin FFmpeg no se pueden preparar copias"}"""))
        assertFalse(plan.ligera)
        assertEquals("Sin FFmpeg no se pueden preparar copias", plan.aviso)
    }

    @Test
    fun tiempoQueFaltaRedondeadoHaciaArriba() {
        assertEquals("1 min", duracionAproximada(5))
        assertEquals("1 min", duracionAproximada(60))
        assertEquals("2 min", duracionAproximada(61))
        assertEquals("59 min", duracionAproximada(59 * 60))
        assertEquals("1 h", duracionAproximada(3600))
        assertEquals("1 h 20 min", duracionAproximada(80 * 60))
    }

    // ---------- descargas guardadas ----------

    @Test
    fun laDescargaQueSePreparaSeGuardaYSeLee() {
        val d = Descarga(
            ruta = "Peli 4K (2023)/Peli.mkv", titulo = "Peli", idSistema = -1, archivo = "/x/abc.mkv", poster = null,
            subtitulos = emptyList(), tamano = 50_000_000, preparando = true,
            url = "/media/Peli%204K%20(2023)/Peli.mkv?u=ana&e=1&f=xyz", comprimida = true,
        )
        val leida = Descarga.desdeJson(JSONObject(d.aJson().toString()))
        assertEquals(d, leida)
    }

    @Test
    fun lasDescargasDeLaVersionAnteriorSiguenValiendo() {
        // Así guardaba la 1.4.0 una descarga: sin preparando, url ni comprimida.
        val vieja = JSONObject(
            """{"ruta":"Peli/Peli.mp4","titulo":"Peli","id":12,"archivo":"/x/abc.mp4","poster":null,"tamano":700,
            "subtitulos":[],"obra":null,"serie":null,"temporada":null,"episodio":null,"nombre_episodio":null,"version":null}""",
        )
        val d = Descarga.desdeJson(vieja)
        assertFalse(d.preparando)
        assertFalse(d.comprimida)
        assertNull(d.url)
        assertEquals(12L, d.idSistema)
    }

    @Test
    fun prepararNoCuentaComoTerminada() {
        val info = InfoDescarga(EstadoDescarga.PREPARANDO, 400, 1000, "Preparando en MiCine 40 %")
        assertTrue(info.activa)
        assertEquals(0.4f, info.fraccion, 0.0001f)
    }
}
