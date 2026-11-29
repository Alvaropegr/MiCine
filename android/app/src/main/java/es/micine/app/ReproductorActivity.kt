package es.micine.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.math.abs

/**
 * Reproductor a pantalla completa con el motor de VLC: abre prácticamente cualquier formato
 * (MKV, AVI, WMV, MOV, audio AC3/DTS…), tanto por la red como desde una descarga.
 * Se maneja con el dedo en el móvil y con el mando en la tele (Fire TV).
 */
class ReproductorActivity : AppCompatActivity() {

    private lateinit var libVlc: LibVLC
    private lateinit var reproductor: MediaPlayer
    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var controles: View
    private lateinit var cargando: ProgressBar
    private lateinit var aviso: TextView
    private lateinit var botonReproducir: ImageButton
    private lateinit var posicion: SeekBar
    private lateinit var textoTiempo: TextView
    private lateinit var textoDuracion: TextView
    private lateinit var textoBusqueda: TextView
    private lateinit var botonSiguiente: View
    private lateinit var panelSiguiente: View
    private lateinit var cuentaSiguiente: TextView

    private lateinit var ruta: String
    private lateinit var origen: String
    private var subtitulosExternos: List<String> = emptyList()
    private var inicioMs = 0L
    private var duracionMs = 0L
    private var arrastrando = false
    private var ultimoGuardado = 0L
    private var seguirAlVolver = true
    private var escala = 0

    /** Entre onStart y onStop: el vídeo está a la vista. */
    private var enPantalla = false

    // Cambiar el estilo de los subtítulos obliga a volver a abrir el vídeo (VLC solo lo lee al crearse):
    // se hace en el mismo punto, con el mismo audio y los mismos subtítulos, y en pausa si lo estaba.
    private var estiloPendiente = false
    private var pistasPendientes: Pistas? = null
    private var restaurarPistasHasta = 0L
    private var pausarAlEmpezar = false
    private val aplicarEstilo = Runnable { aplicarEstiloSubtitulos() }

    /** Audio y subtítulos elegidos (por número de pista y, por si cambiara, por nombre). */
    private class Pistas(val audio: Int, val nombreAudio: String?, val subtitulo: Int, val nombreSubtitulo: String?)

    /** Episodio que va después de este (si lo hay) y segundos que faltan para que empiece solo. */
    private var siguiente: Siguiente? = null
    private var segundosSiguiente = 0
    private var terminado = false

    // Avance y retroceso con el mando, como en Netflix: las pulsaciones seguidas se suman
    // (y aceleran) y el salto se hace al dejar de pulsar.
    private var destinoBusqueda = -1L
    private var origenBusqueda = 0L
    private var sentidoBusqueda = 0
    private var pulsaciones = 0
    private var ultimaBusqueda = 0L

    private val manejador = Handler(Looper.getMainLooper())
    private val ocultarControles = Runnable { mostrarControles(false) }
    private val ocultarAviso = Runnable { aviso.isVisible = false }
    private val confirmarBusqueda = Runnable { aplicarBusqueda() }
    private val cuentaAtras = object : Runnable {
        override fun run() {
            segundosSiguiente--
            if (segundosSiguiente <= 0) {
                irAlSiguiente()
            } else {
                pintarCuenta()
                manejador.postDelayed(this, 1000)
            }
        }
    }

    /** Atrás con el mando dentro de los controles: primero se ocultan; la siguiente vez se sale. */
    private val atrasOcultaControles = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (destinoBusqueda >= 0) cancelarBusqueda() else mostrarControles(false)
        }
    }

    private val escalas = listOf(
        MediaPlayer.ScaleType.SURFACE_BEST_FIT to "Ajustar a la pantalla",
        MediaPlayer.ScaleType.SURFACE_FILL to "Rellenar la pantalla",
        MediaPlayer.ScaleType.SURFACE_16_9 to "16:9",
        MediaPlayer.ScaleType.SURFACE_4_3 to "4:3",
        MediaPlayer.ScaleType.SURFACE_ORIGINAL to "Tamaño original",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reproductor)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pantallaCompleta()

        ruta = intent.getStringExtra(EXTRA_RUTA).orEmpty()
        origen = intent.getStringExtra(EXTRA_ORIGEN).orEmpty()
        inicioMs = intent.getLongExtra(EXTRA_INICIO_MS, 0L)
        subtitulosExternos = intent.getStringArrayListExtra(EXTRA_SUBTITULOS).orEmpty()

        videoLayout = findViewById(R.id.video)
        controles = findViewById(R.id.controles)
        cargando = findViewById(R.id.cargando)
        aviso = findViewById(R.id.aviso)
        botonReproducir = findViewById(R.id.reproducir)
        posicion = findViewById(R.id.posicion)
        textoTiempo = findViewById(R.id.tiempo)
        textoDuracion = findViewById(R.id.duracion)
        textoBusqueda = findViewById(R.id.busqueda)
        botonSiguiente = findViewById(R.id.botonSiguiente)
        panelSiguiente = findViewById(R.id.panelSiguiente)
        cuentaSiguiente = findViewById(R.id.cuentaSiguiente)
        findViewById<TextView>(R.id.titulo).text = intent.getStringExtra(EXTRA_TITULO)
        siguiente = buscarSiguiente(this, ruta)
        botonSiguiente.isVisible = siguiente != null

        // Que los botones no queden debajo de la cámara frontal ni de los bordes curvos.
        ViewCompat.setOnApplyWindowInsetsListener(controles) { vista, insets ->
            val borde = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemGestures())
            vista.updatePadding(left = borde.left, right = borde.right)
            insets
        }
        // En la tele, margen de seguridad: algunas recortan los bordes de la imagen.
        if (esTele(this)) {
            findViewById<View>(R.id.barraSuperior).setPaddingRelative(dp(40), dp(20), dp(40), 0)
            findViewById<View>(R.id.barraInferior).setPaddingRelative(dp(48), 0, dp(48), dp(24))
        }

        abrirVideo(inicioMs)
        if (inicioMs > 0) mostrarAviso("Continuando desde ${formatoTiempo(inicioMs)}", 3000)

        onBackPressedDispatcher.addCallback(this, atrasOcultaControles)
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> actualizarAtras() }
        configurarControles()
        // Con el mando se empieza en Reproducir/Pausa (en modo táctil no hace nada).
        botonReproducir.requestFocus()
        actualizarAtras()
    }

    /** Crea VLC con el estilo de subtítulos guardado (solo lo lee al crearse) y abre el vídeo en [desdeMs]. */
    private fun abrirVideo(desdeMs: Long) {
        libVlc = LibVLC(this, OPCIONES_VLC + EstiloSubs.leer(this).opcionesVlc())
        reproductor = MediaPlayer(libVlc)
        val media = if (origen.startsWith("http")) Media(libVlc, Uri.parse(origen)) else Media(libVlc, origen)
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=2500")
        if (desdeMs > 0) media.addOption(":start-time=${desdeMs / 1000.0}")
        subtitulosExternos.forEach { media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, it)) }
        reproductor.media = media
        media.release()
        reproductor.setEventListener(::alEvento)
    }

    private fun cerrarVideo() {
        reproductor.setEventListener(null)
        reproductor.stop()
        reproductor.release()
        libVlc.release()
    }

    override fun onStart() {
        super.onStart()
        enPantalla = true
        // Se cambió el estilo de los subtítulos y se salió de la app antes de aplicarlo.
        if (estiloPendiente && !terminado) volverAAbrir(enPausa = false)
        reproductor.attachViews(videoLayout, null, true, false)
        reproductor.videoScale = escalas[escala].first
        if (seguirAlVolver) reproductor.play()
        // Se salió de la app con la cuenta atrás en marcha: al volver empieza de nuevo.
        if (panelSiguiente.isVisible) empezarCuenta()
    }

    override fun onStop() {
        super.onStop()
        enPantalla = false
        manejador.removeCallbacks(aplicarEstilo)
        seguirAlVolver = reproductor.isPlaying
        guardarProgreso()
        reproductor.pause()
        reproductor.detachViews()
        manejador.removeCallbacks(cuentaAtras)
    }

    override fun onDestroy() {
        super.onDestroy()
        manejador.removeCallbacksAndMessages(null)
        cerrarVideo()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) pantallaCompleta()
    }

    override fun dispatchKeyEvent(evento: KeyEvent): Boolean {
        if (tecla(evento)) return true
        val atendida = super.dispatchKeyEvent(evento)
        // Mientras se usa el mando, los controles no se esconden.
        if (controles.isVisible) programarOcultar()
        return atendida
    }

    /** Mando de la tele, teclado o mando de juegos. Devuelve true si la tecla ya está atendida. */
    private fun tecla(evento: KeyEvent): Boolean {
        // Con el aviso del siguiente episodio, el mando se mueve por sus botones como siempre.
        if (panelSiguiente.isVisible) return false
        val pulsada = evento.action == KeyEvent.ACTION_DOWN
        val primera = pulsada && evento.repeatCount == 0
        val enControles = controles.isVisible && controles.hasFocus()
        when (evento.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (primera) {
                aplicarBusqueda()
                alternarPausa()
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (primera) {
                aplicarBusqueda()
                reproductor.play()
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (primera) {
                aplicarBusqueda()
                reproductor.pause()
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (pulsada) buscar(1, 30_000, evento, acelerar = false)
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (pulsada) buscar(-1, 30_000, evento, acelerar = false)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // Entre los botones, las flechas pasan de uno a otro; en la barra de progreso
                // (o con los controles ocultos) avanzan o retroceden.
                if (enControles && !posicion.isFocused) return false
                if (pulsada) buscar(if (evento.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1, 10_000, evento, acelerar = true)
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (enControles) return false
                if (primera) mostrarControles(true, botonReproducir)
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> when {
                destinoBusqueda >= 0 -> if (primera) aplicarBusqueda()
                enControles -> return false
                // Con los controles ocultos, como en Netflix: aparecen y se pausa (o se sigue).
                primera -> {
                    mostrarControles(true, botonReproducir)
                    alternarPausa()
                }
            }
            else -> return false
        }
        return true
    }

    private fun pantallaCompleta() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configurarControles() {
        findViewById<View>(R.id.atras).setOnClickListener { finish() }
        botonReproducir.setOnClickListener { alternarPausa() }
        findViewById<View>(R.id.retroceder).setOnClickListener { saltar(-10_000) }
        findViewById<View>(R.id.avanzar).setOnClickListener { saltar(10_000) }
        findViewById<View>(R.id.botonSubtitulos).setOnClickListener { elegirSubtitulos() }
        findViewById<View>(R.id.botonAudio).setOnClickListener { elegirAudio() }
        botonSiguiente.setOnClickListener {
            guardarProgreso()
            siguiente = buscarSiguiente(this, ruta) ?: siguiente
            irAlSiguiente()
        }
        findViewById<View>(R.id.verSiguiente).setOnClickListener { irAlSiguiente() }
        findViewById<View>(R.id.cancelarSiguiente).setOnClickListener { finish() }
        findViewById<View>(R.id.botonFormato).setOnClickListener {
            escala = (escala + 1) % escalas.size
            reproductor.videoScale = escalas[escala].first
            mostrarAviso(escalas[escala].second)
            programarOcultar()
        }

        posicion.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(barra: SeekBar, valor: Int, delUsuario: Boolean) {
                if (delUsuario) textoTiempo.text = formatoTiempo(valor * 1000L)
            }

            override fun onStartTrackingTouch(barra: SeekBar) {
                arrastrando = true
                manejador.removeCallbacks(ocultarControles)
            }

            override fun onStopTrackingTouch(barra: SeekBar) {
                arrastrando = false
                reproductor.time = barra.progress * 1000L
                programarOcultar()
            }
        })

        // Un toque muestra u oculta los controles; doble toque a un lado salta 10 segundos.
        val gestos = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            // Sin aceptar el primer contacto, Android no manda el resto del toque y no se detecta nada.
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!panelSiguiente.isVisible) mostrarControles(!controles.isVisible)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (panelSiguiente.isVisible) return true
                val ancho = findViewById<View>(R.id.raiz).width
                when {
                    e.x < ancho / 3f -> saltar(-10_000)
                    e.x > ancho * 2 / 3f -> saltar(10_000)
                    else -> alternarPausa()
                }
                return true
            }
        })
        val tocar = View.OnTouchListener { _, evento -> gestos.onTouchEvent(evento) }
        findViewById<View>(R.id.raiz).setOnTouchListener(tocar)
        controles.setOnTouchListener(tocar)
        programarOcultar()
    }

    private fun alEvento(evento: MediaPlayer.Event) {
        when (evento.type) {
            MediaPlayer.Event.Buffering -> cargando.isVisible = evento.buffering < 100f
            MediaPlayer.Event.Playing -> {
                cargando.isVisible = false
                botonReproducir.setImageResource(R.drawable.ic_pause)
                programarOcultar()
                restaurarPistas()
                if (pausarAlEmpezar) {
                    pausarAlEmpezar = false
                    reproductor.pause()
                }
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESSelected -> restaurarPistas()
            MediaPlayer.Event.Paused -> {
                botonReproducir.setImageResource(R.drawable.ic_play)
                mostrarControles(true)
            }
            MediaPlayer.Event.LengthChanged -> {
                duracionMs = evento.lengthChanged
                posicion.max = (duracionMs / 1000).toInt()
                textoDuracion.text = formatoTiempo(duracionMs)
            }
            MediaPlayer.Event.TimeChanged -> {
                if (!arrastrando) {
                    posicion.progress = (evento.timeChanged / 1000).toInt()
                    textoTiempo.text = formatoTiempo(evento.timeChanged)
                }
                if (SystemClock.elapsedRealtime() - ultimoGuardado > 15_000) guardarProgreso()
                // Tras volver a abrir el vídeo, las pistas se mantienen un par de segundos (VLC elige las suyas al empezar).
                if (pistasPendientes != null && evento.timeChanged >= restaurarPistasHasta) pistasPendientes = null
            }
            MediaPlayer.Event.EndReached -> {
                guardarProgreso(terminada = true)
                terminado = true
                val otro = buscarSiguiente(this, ruta) ?: siguiente
                if (otro != null) ofrecerSiguiente(otro) else finish()
            }
            MediaPlayer.Event.EncounteredError -> {
                cargando.isVisible = false
                mostrarControles(true)
                mostrarAviso("No se pudo reproducir. Comprueba que MiCine sigue encendido en el ordenador o que la descarga terminó bien.", 0)
            }
        }
    }

    /** Al acabar un episodio: «Siguiente episodio», que empieza solo en 10 segundos si no se cancela. */
    private fun ofrecerSiguiente(otro: Siguiente) {
        siguiente = otro
        mostrarControles(false)
        cargando.isVisible = false
        aviso.isVisible = false
        findViewById<TextView>(R.id.tituloSiguiente).text = otro.detalle
        Imagenes.cargar(findViewById<ImageView>(R.id.imagenSiguiente), otro.imagen, anchoMaximo = 400)
        panelSiguiente.isVisible = true
        findViewById<View>(R.id.verSiguiente).requestFocus()
        empezarCuenta()
    }

    private fun empezarCuenta() {
        segundosSiguiente = SEGUNDOS_SIGUIENTE
        pintarCuenta()
        manejador.removeCallbacks(cuentaAtras)
        manejador.postDelayed(cuentaAtras, 1000)
    }

    private fun pintarCuenta() {
        cuentaSiguiente.text = "Empieza en $segundosSiguiente s"
    }

    private fun irAlSiguiente() {
        val otro = siguiente ?: return
        manejador.removeCallbacks(cuentaAtras)
        startActivity(otro.intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
    }

    private fun alternarPausa() {
        if (reproductor.isPlaying) reproductor.pause() else reproductor.play()
    }

    private fun saltar(milisegundos: Long) {
        val destino = (reproductor.time + milisegundos).coerceIn(0, if (duracionMs > 0) duracionMs - 1000 else Long.MAX_VALUE)
        reproductor.time = destino
        mostrarAviso(if (milisegundos < 0) "« 10 s" else "10 s »", 700)
        if (controles.isVisible) programarOcultar()
    }

    /** Avance o retroceso con el mando: cuantas más pulsaciones seguidas, más largo el salto. */
    private fun buscar(sentido: Int, paso: Long, evento: KeyEvent, acelerar: Boolean) {
        val ahora = SystemClock.uptimeMillis()
        if (evento.repeatCount > 0 && ahora - ultimaBusqueda < 100) return // tecla mantenida: diez saltos por segundo como mucho
        ultimaBusqueda = ahora
        if (destinoBusqueda < 0) {
            origenBusqueda = reproductor.time.coerceAtLeast(0)
            destinoBusqueda = origenBusqueda
            pulsaciones = 0
        }
        if (sentido != sentidoBusqueda) pulsaciones = 0
        sentidoBusqueda = sentido
        pulsaciones++
        val factor = when {
            !acelerar || pulsaciones <= 4 -> 1
            pulsaciones <= 10 -> 3
            pulsaciones <= 20 -> 6
            else -> 12
        }
        val maximo = if (duracionMs > 1000) duracionMs - 1000 else Long.MAX_VALUE
        destinoBusqueda = (destinoBusqueda + sentido * paso * factor).coerceIn(0, maximo)

        arrastrando = true
        if (!(controles.isVisible && controles.hasFocus())) mostrarControles(true, posicion)
        manejador.removeCallbacks(ocultarControles)
        posicion.progress = (destinoBusqueda / 1000).toInt()
        textoTiempo.text = formatoTiempo(destinoBusqueda)
        val salto = destinoBusqueda - origenBusqueda
        textoBusqueda.text = "${if (salto < 0) "«" else "»"} ${formatoTiempo(destinoBusqueda)}  ·  ${if (salto < 0) "−" else "+"}${formatoSalto(abs(salto))}"
        textoBusqueda.isVisible = true
        manejador.removeCallbacks(confirmarBusqueda)
        manejador.postDelayed(confirmarBusqueda, 800)
        actualizarAtras()
    }

    private fun aplicarBusqueda() {
        manejador.removeCallbacks(confirmarBusqueda)
        if (destinoBusqueda < 0) return
        reproductor.time = destinoBusqueda
        terminarBusqueda()
    }

    private fun cancelarBusqueda() {
        manejador.removeCallbacks(confirmarBusqueda)
        if (destinoBusqueda < 0) return
        val actual = reproductor.time.coerceAtLeast(0)
        posicion.progress = (actual / 1000).toInt()
        textoTiempo.text = formatoTiempo(actual)
        terminarBusqueda()
    }

    private fun terminarBusqueda() {
        destinoBusqueda = -1
        sentidoBusqueda = 0
        pulsaciones = 0
        arrastrando = false
        textoBusqueda.isVisible = false
        programarOcultar()
        actualizarAtras()
    }

    private fun formatoSalto(milisegundos: Long): String {
        val segundos = milisegundos / 1000
        return when {
            segundos < 60 -> "$segundos s"
            segundos % 60 == 0L -> "${segundos / 60} min"
            else -> "${segundos / 60} min ${segundos % 60} s"
        }
    }

    /** [enfocar]: botón que se elige con el mando al aparecer (si no, Reproducir/Pausa). */
    private fun mostrarControles(mostrar: Boolean, enfocar: View? = null) {
        val teniaFoco = controles.isVisible && controles.hasFocus()
        controles.isVisible = mostrar
        if (mostrar) {
            if (!controles.isInTouchMode && (enfocar != null || !teniaFoco)) (enfocar ?: botonReproducir).requestFocus()
            programarOcultar()
        } else {
            manejador.removeCallbacks(ocultarControles)
        }
        actualizarAtras()
    }

    private fun programarOcultar() {
        manejador.removeCallbacks(ocultarControles)
        if (reproductor.isPlaying && destinoBusqueda < 0) manejador.postDelayed(ocultarControles, 4000)
    }

    private fun actualizarAtras() {
        atrasOcultaControles.isEnabled = destinoBusqueda >= 0 || (controles.isVisible && controles.hasFocus())
    }

    private fun mostrarAviso(texto: String, duracion: Long = 1500) {
        aviso.text = texto
        aviso.isVisible = true
        manejador.removeCallbacks(ocultarAviso)
        if (duracion > 0) manejador.postDelayed(ocultarAviso, duracion)
    }

    private fun elegirSubtitulos() {
        val pistas = reproductor.spuTracks.orEmpty()
        if (pistas.size <= 1) {
            mostrarAviso("Esta película no tiene subtítulos")
            return
        }
        // Junto a las pistas, «Cómo se ven»: tamaño, color, fondo y letra (como en la app de la tele).
        elegirPista("Subtítulos", pistas, reproductor.spuTrack, "Cómo se ven" to ::elegirEstiloSubtitulos) {
            reproductor.spuTrack = it
        }
    }

    /** Tamaño, color, fondo y letra de los subtítulos, en una tira arriba: la película se sigue viendo debajo. */
    private fun elegirEstiloSubtitulos() {
        manejador.removeCallbacks(ocultarControles)
        mostrarControles(false) // que no tapen los subtítulos
        val panel = PanelSubtitulos(this, enReproductor = true) { programarEstilo() }
        val dialogo = MaterialAlertDialogBuilder(this)
            .setView(panel.vista)
            .setBackgroundInsetTop(dp(12))
            .setBackgroundInsetBottom(dp(12))
            .setOnDismissListener {
                if (estiloPendiente) aplicarEstiloSubtitulos()
                programarOcultar()
                pantallaCompleta()
            }
            .create()
        panel.listo?.setOnClickListener { dialogo.dismiss() }
        dialogo.show()
        dialogo.window?.apply {
            setGravity(Gravity.TOP)
            setDimAmount(0.15f)
        }
        panel.enfocar()
    }

    /**
     * Cada cambio se ve en la película en cuanto se deja de pulsar: VLC no cambia el estilo en marcha y hay que
     * volver a abrir el vídeo (tarda un momento), así que no se hace a cada pulsación.
     */
    private fun programarEstilo() {
        estiloPendiente = true
        manejador.removeCallbacks(aplicarEstilo)
        manejador.postDelayed(aplicarEstilo, 1200)
    }

    private fun aplicarEstiloSubtitulos() {
        manejador.removeCallbacks(aplicarEstilo)
        if (!estiloPendiente || !enPantalla) return // fuera de la app: se aplica al volver (onStart)
        if (terminado || panelSiguiente.isVisible) {
            estiloPendiente = false // ya acabó: el siguiente vídeo saldrá con el estilo nuevo
            return
        }
        val enPausa = !reproductor.isPlaying
        reproductor.detachViews()
        volverAAbrir(enPausa)
        reproductor.attachViews(videoLayout, null, true, false)
        reproductor.videoScale = escalas[escala].first
        reproductor.play()
        cargando.isVisible = true
    }

    /**
     * Cierra VLC y lo vuelve a crear (con el estilo de ahora) en el mismo punto, con las mismas pistas.
     * [enPausa]: al empezar a verse, se pausa (estaba en pausa: así se ve el fotograma con el estilo nuevo).
     */
    private fun volverAAbrir(enPausa: Boolean) {
        estiloPendiente = false
        val actual = if (destinoBusqueda >= 0) destinoBusqueda else reproductor.time
        val desde = if (actual > 0) actual else inicioMs
        val audios = reproductor.audioTracks.orEmpty()
        val subtitulos = reproductor.spuTracks.orEmpty()
        val audio = reproductor.audioTrack
        val subtitulo = reproductor.spuTrack
        pistasPendientes = Pistas(
            audio, audios.firstOrNull { it.id == audio }?.name,
            subtitulo, subtitulos.firstOrNull { it.id == subtitulo }?.name,
        )
        restaurarPistasHasta = desde + 2000
        pausarAlEmpezar = enPausa
        cancelarBusqueda()
        cerrarVideo()
        abrirVideo(desde)
    }

    /** Tras volver a abrir el vídeo, vuelve a poner el audio y los subtítulos que se estaban usando. */
    private fun restaurarPistas() {
        val p = pistasPendientes ?: return
        elegirIgual(reproductor.audioTracks.orEmpty(), p.audio, p.nombreAudio, reproductor.audioTrack) { reproductor.audioTrack = it }
        elegirIgual(reproductor.spuTracks.orEmpty(), p.subtitulo, p.nombreSubtitulo, reproductor.spuTrack) { reproductor.spuTrack = it }
    }

    private fun elegirIgual(
        pistas: Array<out MediaPlayer.TrackDescription>, id: Int, nombre: String?, actual: Int, elegir: (Int) -> Unit,
    ) {
        val pista = pistas.firstOrNull { it.id == id } ?: pistas.firstOrNull { nombre != null && it.name == nombre } ?: return
        if (pista.id != actual) elegir(pista.id)
    }

    private fun elegirAudio() {
        val pistas = reproductor.audioTracks.orEmpty()
        if (pistas.size <= 2) { // «Desactivar» y una pista: no hay nada que elegir
            mostrarAviso("Esta película solo tiene un idioma de audio")
            return
        }
        elegirPista("Audio", pistas, reproductor.audioTrack) { reproductor.audioTrack = it }
    }

    /** [otroBoton]: un botón más abajo del todo (nombre y qué hace). */
    private fun elegirPista(
        titulo: String,
        pistas: Array<out MediaPlayer.TrackDescription>,
        actual: Int,
        otroBoton: Pair<String, () -> Unit>? = null,
        elegir: (Int) -> Unit,
    ) {
        manejador.removeCallbacks(ocultarControles)
        val nombres = pistas.map { if (it.id == -1) "Desactivados" else it.name ?: "Pista ${it.id}" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(titulo)
            .setSingleChoiceItems(nombres, pistas.indexOfFirst { it.id == actual }) { dialogo, i ->
                pistasPendientes = null // lo elegido aquí manda
                elegir(pistas[i].id)
                dialogo.dismiss()
            }
            .apply { if (otroBoton != null) setNeutralButton(otroBoton.first) { _, _ -> otroBoton.second() } }
            .setOnDismissListener { programarOcultar(); pantallaCompleta() }
            .show()
    }

    /** Se guarda en el móvil (vale sin conexión) y se intenta mandar a MiCine. */
    private fun guardarProgreso(terminada: Boolean = false) {
        if (duracionMs <= 0 || ruta.isEmpty() || (terminado && !terminada)) return
        val tiempo = if (terminada) duracionMs else reproductor.time
        if (tiempo < 1000) return
        ultimoGuardado = SystemClock.elapsedRealtime()
        val segundos = tiempo / 1000.0
        val duracion = duracionMs / 1000.0
        ProgresoLocal(this).guardar(ruta, segundos, duracion)
        val sesion = Sesion(this)
        if (sesion.iniciada) {
            val api = sesion.api()
            ambitoApp.launch { runCatching { api.progreso(ruta, segundos, duracion) } }
        }
    }

    companion object {
        const val EXTRA_TITULO = "titulo"
        const val EXTRA_RUTA = "ruta"
        const val EXTRA_ORIGEN = "origen"
        const val EXTRA_SUBTITULOS = "subtitulos"
        const val EXTRA_INICIO_MS = "inicio_ms"
        private const val SEGUNDOS_SIGUIENTE = 10
        private val OPCIONES_VLC = listOf("--audio-time-stretch", "--http-reconnect", "--no-stats")
    }
}
