package es.micine.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

/** Cada ajuste de cómo se ven los subtítulos y sus opciones [valor, nombre]: los mismos que en la app de la tele. */
enum class AjusteSubs(val titulo: String, val defecto: String, val opciones: List<Pair<String, String>>) {
    TAMANO("Tamaño", "normal", listOf("pequeno" to "Pequeño", "normal" to "Normal", "grande" to "Grande", "enorme" to "Muy grande")),
    COLOR("Color", "blanco", listOf("blanco" to "Blanco", "amarillo" to "Amarillo", "cian" to "Azul claro", "verde" to "Verde")),
    FONDO("Fondo", "caja", listOf("caja" to "Caja oscura", "negro" to "Caja negra", "ninguno" to "Sin caja, con borde")),
    LETRA("Letra", "normal", listOf("normal" to "Normal", "negrita" to "Negrita")),
    ;

    /** «Grande», «Amarillo»… (null si ese valor no existe). */
    fun nombre(valor: String?): String? = opciones.firstOrNull { it.first == valor }?.second
}

/** Cómo se ven los subtítulos en este aparato: un valor por ajuste (lo que falte o no exista, como viene). */
class EstiloSubs private constructor(private val valores: Map<AjusteSubs, String>) {

    fun valor(ajuste: AjusteSubs): String = valores.getValue(ajuste)

    fun nombre(ajuste: AjusteSubs): String = ajuste.nombre(valor(ajuste)).orEmpty()

    /** El valor siguiente (paso 1) o el anterior (paso -1) de un ajuste, dando la vuelta al llegar al final. */
    fun cambiar(ajuste: AjusteSubs, paso: Int): EstiloSubs {
        val opciones = ajuste.opciones
        val i = opciones.indexOfFirst { it.first == valor(ajuste) }.coerceAtLeast(0)
        return EstiloSubs(valores + (ajuste to opciones[(i + paso).mod(opciones.size)].first))
    }

    /** Tamaño respecto al normal (como en la tele: 40, 52, 64 y 78 px). */
    val escala: Float
        get() = when (valor(AjusteSubs.TAMANO)) {
            "pequeno" -> 0.75f
            "grande" -> 1.3f
            "enorme" -> 1.6f
            else -> 1f
        }

    val colorTexto: Int
        get() = when (valor(AjusteSubs.COLOR)) {
            "amarillo" -> 0xFFFFE14D.toInt()
            "cian" -> 0xFF7EE6FF.toInt()
            "verde" -> 0xFF8CFF7A.toInt()
            else -> Color.WHITE
        }

    /** Opacidad (0-255) de la caja negra detrás del texto: oscura (55 %), negra (92 %) o ninguna (entonces, con borde). */
    val opacidadCaja: Int
        get() = when (valor(AjusteSubs.FONDO)) {
            "negro" -> 235
            "ninguno" -> 0
            else -> 140
        }

    val negrita: Boolean get() = valor(AjusteSubs.LETRA) == "negrita"

    /**
     * Opciones de VLC con este estilo. VLC solo las lee al crearse: para cambiarlas viendo algo hay que
     * volver a abrir el vídeo (lo hace el reproductor, en el mismo punto).
     */
    fun opcionesVlc(): List<String> = listOfNotNull(
        // Alto de la imagen entre este número: 16 es el tamaño normal de VLC (el de siempre).
        "--freetype-rel-fontsize=${(16 / escala).roundToInt()}",
        "--freetype-color=${colorTexto and 0xFFFFFF}",
        "--freetype-background-color=0",
        "--freetype-background-opacity=$opacidadCaja",
        // Sin caja, el borde negro más grueso para que se lea sobre cualquier imagen.
        "--freetype-outline-thickness=${if (opacidadCaja == 0) 6 else 4}",
        "--freetype-bold".takeIf { negrita },
    )

    fun guardar(context: Context) = preferencias(context).edit {
        AjusteSubs.entries.forEach { putString(clave(it), valor(it)) }
    }

    override fun equals(other: Any?) = other is EstiloSubs && other.valores == valores

    override fun hashCode() = valores.hashCode()

    companion object {
        val COMO_VIENE = de(emptyMap())

        fun de(valores: Map<AjusteSubs, String?>) =
            EstiloSubs(AjusteSubs.entries.associateWith { a -> valores[a]?.takeIf { a.nombre(it) != null } ?: a.defecto })

        private fun preferencias(context: Context) = context.getSharedPreferences("preferencias", Context.MODE_PRIVATE)

        private fun clave(ajuste: AjusteSubs) = "subtitulos_" + ajuste.name.lowercase()

        fun leer(context: Context): EstiloSubs {
            val prefs = preferencias(context)
            return de(AjusteSubs.entries.associateWith { prefs.getString(clave(it), null) })
        }
    }
}

/** Pinta una línea de muestra con el estilo: tamaño, color, caja o borde y letra. [base]: tamaño normal en sp. */
fun pintarMuestra(texto: TextView, estilo: EstiloSubs, base: Float) {
    val contexto = texto.context
    texto.setTextColor(estilo.colorTexto)
    texto.setTextSize(TypedValue.COMPLEX_UNIT_SP, base * estilo.escala)
    texto.typeface = if (estilo.negrita) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    if (estilo.opacidadCaja > 0) {
        texto.background = GradientDrawable().apply {
            setColor(Color.argb(estilo.opacidadCaja, 0, 0, 0))
            cornerRadius = contexto.dp(6).toFloat()
        }
        texto.setShadowLayer(contexto.dp(2).toFloat(), 0f, 0f, Color.BLACK)
    } else {
        texto.background = null
        // Un halo negro ceñido hace de borde.
        texto.setShadowLayer(contexto.dp(3).toFloat(), 0f, 0f, Color.BLACK)
    }
}

/**
 * Los ajustes de los subtítulos, con el mando o con el dedo. Cada cambio se guarda al momento y se avisa con
 * [alCambiar]. [enReproductor]: una tira arriba (para seguir viendo la película debajo) en la que ◀ ▶ eligen
 * y OK cambia; si no, filas como en la tele, en las que ▲ ▼ eligen y ◀ ▶ (u OK) cambian.
 */
class PanelSubtitulos(
    private val contexto: Context,
    private val enReproductor: Boolean,
    private val alCambiar: (EstiloSubs) -> Unit,
) {
    var estilo: EstiloSubs = EstiloSubs.leer(contexto)
        private set

    val vista: View = LayoutInflater.from(contexto)
        .inflate(if (enReproductor) R.layout.tira_subtitulos else R.layout.panel_subtitulos, null, false)

    /** Botón «Listo» de la tira del reproductor (lo conecta quien la enseña). */
    val listo: View? = vista.findViewById(R.id.listo)

    private val contenedor: LinearLayout = vista.findViewById(R.id.ajustes)
    private val valores = HashMap<AjusteSubs, TextView>()
    private val muestras = listOfNotNull<TextView>(vista.findViewById(R.id.muestra1), vista.findViewById(R.id.muestra2))
    private val tele = esTele(contexto)
    private var primera: View? = null

    init {
        AjusteSubs.entries.forEachIndexed { i, ajuste -> contenedor.addView(crearFila(ajuste), i) }
        vista.findViewById<TextView>(R.id.ayuda).text = when {
            !tele -> "Toca una opción para cambiarla."
            enReproductor -> "◀ ▶ elegir  ·  OK cambiar  ·  Atrás para seguir viendo"
            else -> "▲ ▼ elegir  ·  ◀ ▶ cambiar"
        }
        vista.findViewById<View>(R.id.restablecer).setOnClickListener { cambiar(EstiloSubs.COMO_VIENE) }
        // En pantallas anchas (la tele, tabletas), la muestra va a la derecha de las opciones: siempre a la vista.
        if (!enReproductor && contexto.resources.configuration.screenWidthDp >= 600) {
            vista.findViewById<LinearLayout>(R.id.raizPanel).orientation = LinearLayout.HORIZONTAL
            vista.findViewById<View>(R.id.columnaAjustes).layoutParams =
                LinearLayout.LayoutParams(contexto.dp(340), ViewGroup.LayoutParams.WRAP_CONTENT)
            vista.findViewById<View>(R.id.escena).layoutParams =
                LinearLayout.LayoutParams(contexto.dp(300), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = contexto.dp(16) }
        }
        pintar()
    }

    /** Con el mando, se empieza en la primera opción. */
    fun enfocar() {
        primera?.requestFocus()
    }

    private fun crearFila(ajuste: AjusteSubs): View {
        val fila = LayoutInflater.from(contexto).inflate(R.layout.item_ajuste, contenedor, false) as LinearLayout
        val nombre = fila.findViewById<TextView>(R.id.ajusteNombre)
        nombre.text = ajuste.titulo
        valores[ajuste] = fila.findViewById(R.id.ajusteValor)
        if (enReproductor) {
            // En la tira: el nombre encima y el valor debajo, en una cajita.
            fila.orientation = LinearLayout.VERTICAL
            fila.minimumHeight = 0
            fila.setPaddingRelative(contexto.dp(10), contexto.dp(6), contexto.dp(10), contexto.dp(6))
            fila.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = contexto.dp(6) }
            nombre.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            nombre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            nombre.setTextColor(ContextCompat.getColor(contexto, R.color.tenue))
        }
        fila.setOnClickListener { cambiar(estilo.cambiar(ajuste, 1)) }
        fila.findViewById<View>(R.id.ajusteAnterior).setOnClickListener { cambiar(estilo.cambiar(ajuste, -1)) }
        fila.findViewById<View>(R.id.ajusteSiguiente).setOnClickListener { cambiar(estilo.cambiar(ajuste, 1)) }
        if (!enReproductor) {
            // En las filas, ◀ ▶ cambian el valor (en la tira, pasan de una opción a otra).
            fila.setOnKeyListener { _, codigo, evento ->
                val paso = when (codigo) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> -1
                    KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    else -> return@setOnKeyListener false
                }
                if (evento.action == KeyEvent.ACTION_DOWN) cambiar(estilo.cambiar(ajuste, paso))
                true
            }
        }
        if (primera == null) primera = fila
        return fila
    }

    private fun cambiar(nuevo: EstiloSubs) {
        if (nuevo == estilo) return
        estilo = nuevo
        nuevo.guardar(contexto)
        pintar()
        alCambiar(nuevo)
    }

    private fun pintar() {
        valores.forEach { (ajuste, texto) -> texto.text = estilo.nombre(ajuste) }
        muestras.forEach { pintarMuestra(it, estilo, if (enReproductor) 16f else 18f) }
    }
}

/** Ajustes de este aparato (desde el menú o, en la tele, desde la columna de la izquierda): cómo se ven los subtítulos. */
fun mostrarAjustes(context: Context) {
    val panel = PanelSubtitulos(context, enReproductor = false) {}
    MaterialAlertDialogBuilder(context)
        .setTitle("Ajustes")
        .setView(panel.vista)
        .setPositiveButton("Listo", null)
        // Que quepa entero en la tele (por defecto deja mucho margen arriba y abajo).
        .setBackgroundInsetTop(context.dp(16))
        .setBackgroundInsetBottom(context.dp(16))
        .show()
    panel.enfocar()
}
