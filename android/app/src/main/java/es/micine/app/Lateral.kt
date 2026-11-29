package es.micine.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

/** Lo que la columna de la izquierda de la tele le pide a la pantalla principal. */
interface ManejoLateral {
    /** Enseña la sección [id] (null = Inicio) en la pestaña del catálogo. */
    fun irSeccion(id: String?)

    fun buscar()

    fun ajustes()
}

/**
 * Solo en la tele, como en la app de la tele Samsung: a la izquierda, siempre a la vista, la columna de secciones
 * (Buscar, Inicio, Películas, Series…, Ajustes) y, a su derecha, el abecedario de la cuadrícula «de la A a la Z».
 *
 * Con el mando: ◀ desde la primera columna de la cuadrícula va al abecedario (a la letra del título elegido) y,
 * desde la primera carátula de una fila, a las secciones. En el abecedario, ▲ ▼ cambian de letra y la cuadrícula
 * ya va enseñando (y marca) el primer título de esa letra; ▶ u OK entran en ella y ◀ pasa a las secciones.
 * En las secciones, OK cambia de sección y el foco se queda en la columna (▶ va a su abecedario).
 * Atrás vuelve a la carátula donde se estaba.
 */
class LateralTele(
    private val columna: View,
    private val secciones: LinearLayout,
    private val abecedario: LinearLayout,
    private val listaPeliculas: RecyclerView,
    private val listaDescargas: RecyclerView,
    private val adaptador: AdaptadorCatalogo,
    private val manejo: ManejoLateral,
) {
    private enum class Tipo { BUSCAR, SECCION, AJUSTES }

    private class Entrada(val tipo: Tipo, val icono: Int, val titulo: String, val seccion: String? = null)

    /** Dónde estaba el foco al ir a la izquierda. [enFila]: posición dentro de una fila horizontal. */
    private class Vuelta(val lista: RecyclerView, val posicion: Int, val enFila: Int?)

    private val contexto = columna.context
    private var entradas: List<Entrada> = emptyList()
    private var vistas: List<View> = emptyList()
    private var seccionesPintadas: List<Seccion>? = null
    private var seccionActual: String? = null
    private var enCatalogo = true

    private val letrasVistas: List<TextView>

    /** Letra → posición en la lista de su primer título (vacío: esta pantalla no tiene abecedario). */
    private var letras: Map<Char, Int> = emptyMap()

    /** La letra del título elegido en la cuadrícula (se ve en blanco). */
    private var letraActual: Char? = null
    private var vuelta: Vuelta? = null

    /** Carátula marcada mientras se recorre el abecedario (-1: ninguna). */
    private var marcada = -1

    init {
        columna.isVisible = true
        columna.isFocusable = false // el ScrollView no: solo sus secciones
        abecedario.clipChildren = false // la letra elegida crece un poco
        abecedario.clipToPadding = false
        letrasVistas = LETRAS.indices.map { crearLetra(it) }
        pintarSecciones(emptyList(), null, enCatalogo = true)
        pintarLetras(emptyMap())
    }

    /** Si el foco está en la columna de secciones o en el abecedario (entonces Atrás vuelve a la lista). */
    val tieneFoco: Boolean get() = secciones.hasFocus() || abecedario.hasFocus()

    // ---------- pintar ----------

    /** [lista]: las secciones que se pueden elegir (como las pestañas); [actual]: la que se ve (null = Inicio). */
    fun pintarSecciones(lista: List<Seccion>, actual: String?, enCatalogo: Boolean) {
        seccionActual = actual
        this.enCatalogo = enCatalogo
        if (lista != seccionesPintadas) {
            seccionesPintadas = lista
            val enfocada = vistas.indexOfFirst { it.hasFocus() }
            entradas = buildList {
                add(Entrada(Tipo.BUSCAR, R.drawable.ic_buscar, "Buscar"))
                add(Entrada(Tipo.SECCION, R.drawable.ic_casa, "Inicio"))
                lista.forEach { add(Entrada(Tipo.SECCION, iconoSeccion(it.id), it.titulo, it.id)) }
                add(Entrada(Tipo.AJUSTES, R.drawable.ic_ajustes, "Ajustes"))
            }
            secciones.removeAllViews()
            vistas = entradas.mapIndexed { i, e -> crearEntrada(i, e) }
            vistas.getOrNull(enfocada)?.requestFocus()
        }
        entradas.forEachIndexed { i, e ->
            val laQueSeVe = enCatalogo && e.tipo == Tipo.SECCION && e.seccion == actual
            vistas[i].isSelected = laQueSeVe
            vistas[i].findViewById<View>(R.id.lateralMarca).visibility = if (laQueSeVe) View.VISIBLE else View.INVISIBLE
        }
    }

    /** [nuevas]: letra → posición del primer título de la cuadrícula «de la A a la Z» (vacío: sin abecedario). */
    fun pintarLetras(nuevas: Map<Char, Int>) {
        letras = nuevas
        abecedario.isVisible = nuevas.isNotEmpty()
        pintarColoresLetras()
    }

    /** Sin títulos, apagadas (y el mando no se para en ellas); con títulos, más claras; la del título elegido, en blanco. */
    private fun pintarColoresLetras() {
        LETRAS.forEachIndexed { j, letra ->
            val hay = letra in letras
            val normal = when {
                hay && letra == letraActual -> Color.WHITE
                hay -> COLOR_HAY
                else -> COLOR_SIN
            }
            letrasVistas[j].isFocusable = hay
            letrasVistas[j].setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(COLOR_FOCO, normal)))
        }
    }

    /** Lo llama la pantalla cada vez que el foco cambia de sitio. */
    fun alCambiarFoco(nuevo: View?) {
        if (marcada >= 0 && nuevo?.parent !== abecedario) desmarcar()
        val letra = nuevo?.let { posicionEnRejilla(it) }?.let { tituloEn(it) }?.let(::letraDe)
        if (letra != letraActual) {
            letraActual = letra
            pintarColoresLetras()
        }
    }

    private fun crearEntrada(i: Int, e: Entrada): View {
        val vista = LayoutInflater.from(contexto).inflate(R.layout.item_lateral, secciones, false)
        vista.findViewById<ImageView>(R.id.lateralIcono).setImageResource(e.icono)
        vista.findViewById<TextView>(R.id.lateralNombre).text = e.titulo
        vista.contentDescription = e.titulo
        // Ajustes, un poco aparte.
        if (e.tipo == Tipo.AJUSTES) (vista.layoutParams as ViewGroup.MarginLayoutParams).topMargin = contexto.dp(14)
        vista.setOnClickListener { pulsar(i) }
        secciones.addView(vista)
        return vista
    }

    private fun crearLetra(j: Int): TextView {
        val vista = TextView(contexto)
        // Con margen a los lados: elegida crece un 35 % y tiene que caber.
        vista.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            marginStart = contexto.dp(4)
            marginEnd = contexto.dp(4)
        }
        vista.text = LETRAS[j].toString()
        vista.gravity = Gravity.CENTER
        vista.textSize = 11f
        vista.typeface = Typeface.DEFAULT_BOLD
        vista.includeFontPadding = false
        vista.setBackgroundResource(R.drawable.fondo_letra)
        vista.setOnClickListener { entrarEnRejilla(j) }
        vista.setOnFocusChangeListener { v, foco ->
            val escala = if (foco) 1.35f else 1f
            v.animate().scaleX(escala).scaleY(escala).setDuration(120).start()
        }
        abecedario.addView(vista)
        return vista
    }

    private fun iconoSeccion(id: String) = when (id) {
        "peliculas" -> R.drawable.ic_peliculas
        "series" -> R.drawable.ic_tele
        "anime" -> R.drawable.ic_estrella
        else -> R.drawable.ic_carpeta
    }

    // ---------- mando ----------

    /** Flechas del mando (antes de que se mueva el foco como siempre). Devuelve true si ya están atendidas. */
    fun tecla(evento: KeyEvent, foco: View?): Boolean {
        if (foco == null || evento.action != KeyEvent.ACTION_DOWN) return false
        return when {
            foco.parent === secciones -> teclaSecciones(evento.keyCode, vistas.indexOf(foco))
            foco.parent === abecedario -> teclaAbecedario(evento.keyCode, letrasVistas.indexOf(foco))
            evento.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> izquierdaDesdeLista(foco)
            else -> false
        }
    }

    private fun teclaSecciones(codigo: Int, i: Int): Boolean {
        when (codigo) {
            // Arriba del todo se sigue a las pestañas, como siempre.
            KeyEvent.KEYCODE_DPAD_UP -> vistas.getOrNull(i - 1)?.requestFocus() ?: return false
            KeyEvent.KEYCODE_DPAD_DOWN -> vistas.getOrNull(i + 1)?.requestFocus()
            KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (letras.isNotEmpty() && listaPeliculas.isVisible) {
                    entrarAbecedario(vuelta?.takeIf { it.lista === listaPeliculas && it.enFila == null }?.posicion)
                } else {
                    volverALista()
                }
            KeyEvent.KEYCODE_DPAD_LEFT -> Unit
            else -> return false
        }
        return true
    }

    private fun teclaAbecedario(codigo: Int, j: Int): Boolean {
        when (codigo) {
            // ⏪ ⏩ del mando: de cinco en cinco letras.
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val paso = if (codigo == KeyEvent.KEYCODE_DPAD_UP || codigo == KeyEvent.KEYCODE_MEDIA_REWIND) -1 else 1
                var saltos = if (codigo == KeyEvent.KEYCODE_DPAD_UP || codigo == KeyEvent.KEYCODE_DPAD_DOWN) 1 else 5
                var destino = -1
                var k = j + paso
                while (k in LETRAS.indices && saltos > 0) {
                    if (LETRAS[k] in letras) {
                        destino = k
                        saltos--
                    }
                    k += paso
                }
                if (destino >= 0) irLetra(destino)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> entrarEnRejilla(j)
            KeyEvent.KEYCODE_DPAD_LEFT -> entrarSecciones()
            else -> return false
        }
        return true
    }

    /** ◀ en el borde izquierdo de la lista: al abecedario o a las secciones. */
    private fun izquierdaDesdeLista(foco: View): Boolean {
        if (listaPeliculas.isVisible && foco.id == R.id.tarjeta) {
            val lista = listaDe(foco) ?: return false
            val celda = lista.findContainingViewHolder(foco) ?: return false
            if (lista === listaPeliculas) {
                // Cuadrícula: solo desde la primera columna.
                val columnaGrid = (celda.itemView.layoutParams as? GridLayoutManager.LayoutParams)?.spanIndex ?: return false
                if (columnaGrid != 0) return false
                val posicion = celda.adapterPosition
                vuelta = Vuelta(listaPeliculas, posicion, null)
                if (letras.isNotEmpty()) entrarAbecedario(posicion) else entrarSecciones()
            } else {
                // Fila horizontal: solo desde su primera carátula, y a las secciones (no es «de la A a la Z»).
                if (celda.adapterPosition != 0) return false
                val fila = listaPeliculas.findContainingViewHolder(lista)?.adapterPosition ?: return false
                vuelta = Vuelta(listaPeliculas, fila, 0)
                entrarSecciones()
            }
            return true
        }
        if (listaDescargas.isVisible && listaDe(foco) === listaDescargas) {
            val celda = listaDescargas.findContainingViewHolder(foco) ?: return false
            if (foco !== celda.itemView) {
                celda.itemView.requestFocus() // del botón de borrar, a su fila
            } else {
                vuelta = Vuelta(listaDescargas, celda.adapterPosition, null)
                entrarSecciones()
            }
            return true
        }
        return false
    }

    private fun pulsar(i: Int) {
        val e = entradas[i]
        when (e.tipo) {
            Tipo.BUSCAR -> manejo.buscar()
            Tipo.AJUSTES -> manejo.ajustes()
            Tipo.SECCION -> {
                vuelta = null
                // Ya estaba aquí: al principio de la sección. Si no, se ve al lado y el foco sigue aquí.
                if (enCatalogo && e.seccion == seccionActual) volverALista() else manejo.irSeccion(e.seccion)
            }
        }
    }

    // ---------- moverse ----------

    /** A la columna de secciones, en la que se está viendo. */
    private fun entrarSecciones() {
        desmarcar()
        val i = entradas.indexOfFirst { it.tipo == Tipo.SECCION && enCatalogo && it.seccion == seccionActual }
            .takeIf { it >= 0 } ?: entradas.indexOfFirst { it.tipo == Tipo.SECCION }
        vistas.getOrNull(i)?.requestFocus()
    }

    /** Al abecedario, en la letra del título de [posicion] (o en la primera que haya). */
    private fun entrarAbecedario(posicion: Int?) {
        val delTitulo = posicion?.let { tituloEn(it) }?.let { LETRAS.indexOf(letraDe(it)) }
        val j = delTitulo?.takeIf { it >= 0 && LETRAS[it] in letras } ?: LETRAS.indexOfFirst { it in letras }
        if (j >= 0) irLetra(j)
    }

    /** Mientras se recorre el abecedario, la cuadrícula ya va enseñando el primer título de cada letra. */
    private fun irLetra(j: Int) {
        val posicion = letras[LETRAS[j]] ?: return
        letrasVistas[j].requestFocus()
        (listaPeliculas.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(posicion, 0)
        marcar(posicion)
    }

    /** ▶ u OK en una letra: a su primer título. */
    private fun entrarEnRejilla(j: Int) {
        val posicion = LETRAS.getOrNull(j)?.let { letras[it] } ?: return
        desmarcar()
        enfocar(listaPeliculas, posicion, null)
    }

    /**
     * Atrás desde la izquierda (o ▶ sin abecedario): a la carátula donde se estaba, o a la primera.
     * Devuelve false si la lista está vacía (no hay adónde volver).
     */
    fun volverALista(): Boolean {
        desmarcar()
        val v = vuelta?.takeIf { it.lista.isVisible && it.posicion >= 0 }
        if (v != null && enfocar(v.lista, v.posicion, v.enFila)) return true
        val lista = if (listaPeliculas.isVisible) listaPeliculas else listaDescargas
        val enFila = if (lista === listaPeliculas && adaptador.elemento(0) is ElementoFila) 0 else null
        return enfocar(lista, 0, enFila)
    }

    /**
     * Lleva el foco a una carátula (o a una fila de Descargas), moviendo la lista si hace falta.
     * Devuelve false si la lista está vacía.
     */
    private fun enfocar(lista: RecyclerView, posicion: Int, enFila: Int?, intentos: Int = 10): Boolean {
        val total = lista.adapter?.itemCount ?: 0
        if (total == 0) return false
        val p = posicion.coerceIn(0, total - 1)
        val celda = lista.findViewHolderForAdapterPosition(p)
        if (celda == null) {
            if (intentos == 10) lista.scrollToPosition(p)
        } else {
            val fila = if (enFila != null) celda.itemView.findViewById<RecyclerView>(R.id.filaLista) else null
            val destino = if (enFila != null && fila != null) {
                val interior = fila.findViewHolderForAdapterPosition(enFila)
                if (interior == null) fila.scrollToPosition(enFila)
                interior?.itemView?.findViewById(R.id.tarjeta)
            } else {
                celda.itemView.findViewById(R.id.tarjeta) ?: celda.itemView.takeIf { it.isFocusable }
            }
            if (destino != null) {
                destino.requestFocus()
                return true
            }
        }
        // Aún no está en pantalla: se vuelve a intentar cuando la lista se haya movido.
        if (intentos > 0) lista.postDelayed({ enfocar(lista, p, enFila, intentos - 1) }, 40)
        return true
    }

    /** Recuadro blanco fino (sin agrandar: el foco sigue en el abecedario) en la carátula a la que se va a entrar. */
    private fun marcar(posicion: Int, intentos: Int = 10) {
        if (marcada != posicion) desmarcar()
        marcada = posicion
        val celda = listaPeliculas.findViewHolderForAdapterPosition(posicion) as? CeldaTarjeta
        if (listaPeliculas.isLayoutRequested || celda == null) {
            // Aún se está moviendo la lista: se marca cuando termine.
            if (intentos > 0) listaPeliculas.postDelayed({ if (marcada == posicion) marcar(posicion, intentos - 1) }, 40)
            return
        }
        celda.tarjeta.setStrokeColor(ColorStateList.valueOf(Color.WHITE))
        celda.tarjeta.strokeWidth = contexto.dp(2)
    }

    private fun desmarcar() {
        val posicion = marcada
        marcada = -1
        if (posicion < 0) return
        val tarjeta: MaterialCardView = (listaPeliculas.findViewHolderForAdapterPosition(posicion) as? CeldaTarjeta)?.tarjeta ?: return
        resaltarTarjeta(tarjeta, tarjeta.isFocused, animar = false)
    }

    // ---------- ayudas ----------

    /** La lista (la principal, una fila o Descargas) más cercana que contiene [vista]. */
    private fun listaDe(vista: View): RecyclerView? {
        var padre = vista.parent
        while (padre != null && padre !is RecyclerView) padre = padre.parent
        return padre as? RecyclerView
    }

    /** Posición de una carátula de la cuadrícula (no de una fila); null si [vista] no es una. */
    private fun posicionEnRejilla(vista: View): Int? {
        if (vista.id != R.id.tarjeta || listaDe(vista) !== listaPeliculas) return null
        return listaPeliculas.findContainingViewHolder(vista)?.adapterPosition?.takeIf { it != RecyclerView.NO_POSITION }
    }

    private fun tituloEn(posicion: Int): String? = (adaptador.elemento(posicion) as? ElementoTarjeta)?.tarjeta?.titulo

    private companion object {
        val COLOR_SIN = 0xFF3F3F4A.toInt()
        val COLOR_HAY = 0xFF8A8A95.toInt()
        val COLOR_FOCO = 0xFF0B0B0F.toInt()
    }
}
