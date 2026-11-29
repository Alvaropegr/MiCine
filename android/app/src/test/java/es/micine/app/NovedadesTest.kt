package es.micine.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pruebas de lo nuevo de la 1.4 (sin Android): buscar MiCine en la red, abecedario y estilo de subtítulos. */
class NovedadesTest {

    // ---------- red de casa ----------

    @Test
    fun soloSeBuscaEnDireccionesDeCasa() {
        assertEquals(RedDeCasa("192.168.1.", 23, 8080), RedDeCasa.de("http://192.168.1.23:8080"))
        assertEquals(RedDeCasa("10.0.0.", 5, 9000), RedDeCasa.de("http://10.0.0.5:9000"))
        assertEquals(RedDeCasa("172.20.3.", 7, 8080), RedDeCasa.de("http://172.20.3.7"))
        assertNull(RedDeCasa.de("http://172.32.0.1:8080")) // fuera de 172.16-31
        assertNull(RedDeCasa.de("http://8.8.8.8:8080"))
        assertNull(RedDeCasa.de("https://192.168.1.23:8080")) // un túnel https no se busca
        assertNull(RedDeCasa.de("http://micine.local:8080"))
        assertNull(RedDeCasa.de("http://192.168.1.300:8080"))
        assertNull(RedDeCasa.de(""))
    }

    @Test
    fun primeroLasDireccionesMasParecidas() {
        val candidatas = RedDeCasa("192.168.1.", 23, 8080).candidatas()
        assertEquals(254, candidatas.size)
        assertEquals(
            listOf("http://192.168.1.23:8080", "http://192.168.1.22:8080", "http://192.168.1.24:8080", "http://192.168.1.21:8080"),
            candidatas.take(4),
        )
        // La nueva de este caso (la .20) se prueba en la primera tanda de 32.
        assertTrue(candidatas.indexOf("http://192.168.1.20:8080") < 32)
        assertEquals((1..254).map { "http://192.168.1.$it:8080" }.toSet(), candidatas.toSet())
    }

    @Test
    fun laDireccionNormalizadaSirveParaBuscar() {
        assertEquals(RedDeCasa("192.168.1.", 20, 8080), RedDeCasa.de(Api.normalizarServidor("192.168.1.20")))
    }

    // ---------- abecedario ----------

    @Test
    fun letraDeCadaTitulo() {
        assertEquals('A', letraDe("Amélie"))
        assertEquals('E', letraDe("Él"))
        assertEquals('N', letraDe("Ñandú"))
        assertEquals('Q', letraDe("¿Qué pasó ayer?"))
        assertEquals('E', letraDe("«El Padrino»"))
        assertEquals('#', letraDe("300"))
        assertEquals('#', letraDe(""))
        assertEquals('#', letraDe("¡!"))
    }

    @Test
    fun primerTituloDeCadaLetra() {
        val letras = primerasPorLetra(listOf("2001", "Alien", "Amélie", "Babe", "Ñu"), desde = 10)
        assertEquals(mapOf('#' to 10, 'A' to 11, 'B' to 13, 'N' to 14), letras)
        assertEquals(27, LETRAS.size)
    }

    // ---------- estilo de los subtítulos ----------

    @Test
    fun estiloPorDefectoComoViene() {
        val estilo = EstiloSubs.de(mapOf(AjusteSubs.TAMANO to "gigante", AjusteSubs.COLOR to null))
        assertEquals(EstiloSubs.COMO_VIENE, estilo)
        assertEquals("Normal", estilo.nombre(AjusteSubs.TAMANO))
        assertEquals("Caja oscura", estilo.nombre(AjusteSubs.FONDO))
        // Normal: el tamaño de siempre de VLC (16) y la caja oscura al 55 %.
        assertTrue("--freetype-rel-fontsize=16" in estilo.opcionesVlc())
        assertTrue("--freetype-background-opacity=140" in estilo.opcionesVlc())
        assertTrue("--freetype-bold" !in estilo.opcionesVlc())
    }

    @Test
    fun cambiarDaLaVuelta() {
        var estilo = EstiloSubs.COMO_VIENE
        estilo = estilo.cambiar(AjusteSubs.TAMANO, 1).cambiar(AjusteSubs.TAMANO, 1)
        assertEquals("Muy grande", estilo.nombre(AjusteSubs.TAMANO))
        assertEquals("Pequeño", estilo.cambiar(AjusteSubs.TAMANO, 1).nombre(AjusteSubs.TAMANO))
        assertEquals("Sin caja, con borde", EstiloSubs.COMO_VIENE.cambiar(AjusteSubs.FONDO, -1).nombre(AjusteSubs.FONDO))
    }

    @Test
    fun opcionesDeVlc() {
        val estilo = EstiloSubs.de(
            mapOf(AjusteSubs.TAMANO to "enorme", AjusteSubs.COLOR to "amarillo", AjusteSubs.FONDO to "ninguno", AjusteSubs.LETRA to "negrita"),
        )
        assertEquals(
            listOf(
                "--freetype-rel-fontsize=10",
                "--freetype-color=${0xFFE14D}",
                "--freetype-background-color=0",
                "--freetype-background-opacity=0",
                "--freetype-outline-thickness=6",
                "--freetype-bold",
            ),
            estilo.opcionesVlc(),
        )
        assertTrue("--freetype-rel-fontsize=21" in EstiloSubs.de(mapOf(AjusteSubs.TAMANO to "pequeno")).opcionesVlc())
        assertTrue("--freetype-rel-fontsize=12" in EstiloSubs.de(mapOf(AjusteSubs.TAMANO to "grande")).opcionesVlc())
    }
}
