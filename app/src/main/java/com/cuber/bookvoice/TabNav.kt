package com.cuber.bookvoice

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat

/** Набор стилей и a11y-приёмов главных экранов (редизайн навигации msg1676+).
 *
 *  Нижних вкладок больше нет: Библиотека — дом (корневое окно), Каталоги и
 *  Настройки — окна поверх. Этим экранам остались общие приёмы: вкладки-фильтры
 *  полки выглядят и звучат как вкладки (styleTab/tabDesc), навигация клавиатурой
 *  (a11yFocus), доступный заголовок окна (focusHeader),
 *  фокус после перерисовки (refocusAfterRebuild) и полный выход (exitApp).
 */
object TabNav {

    // msg5730: цвета берём у палитры на каждом обращении, а не один раз при
    // инициализации объекта — иначе окно, открытое после смены контраста,
    // осталось бы с прежними.
    private val CLEAR = 0x00000000.toInt()

    /** Озвучка роли «вкладка»: «Название, вкладка[, выбрана]». Для вкладок-
     *  фильтров библиотеки (они по роли те же вкладки, что были внизу). */
    fun tabDesc(label: String, selected: Boolean): String =
        label + if (selected) ", вкладка, выбрана" else ", вкладка"

    /** Оформить текст вкладки и полоску-индикатор под состояние [selected].
     *  Активная — акцентным цветом и жирным, с полоской снизу. Для вкладок-
     *  фильтров библиотеки. */
    fun styleTab(label: TextView, ind: View?, selected: Boolean) {
        label.setTextColor(if (selected) Palette.ACCENT else Palette.INK)
        label.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        ind?.setBackgroundColor(if (selected) Palette.ACCENT else CLEAR)
    }

    /** Первый видимый кликабельный потомок [root] в порядке обхода сверху вниз
     *  (сам [root] не проверяем). Null — если кликабельных нет. */
    fun firstFocusable(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            if (c.isFocusable) return c
            if (c is ViewGroup) firstFocusable(c)?.let { return it }
        }
        return null
    }

    /** Восстанавливаем клавиатурный фокус. Фокус в режиме касания
     *  принадлежит службе доступности и не должен перескакивать по таймеру. */
    fun a11yFocus(v: View) {
        if (!v.isShown) return
        if (!v.isInTouchMode && v.isFocusable) v.requestFocus()
        scheduleSettleLog(v)
    }

    /** Через паузу после попыток записать, где в ИТОГЕ сидит фокус ридера — на
     *  нашей цели или ридер всё же утащил его. По этому логу видно, игнорирует
     *  ли Jieshuo перенос или перекрывает его своим падением. */
    private fun scheduleSettleLog(v: View) {
        v.postDelayed({
            if (v.isShown) {
                val all = a11yFocusedAll(v.rootView)
                // Кроме доступностного фокуса пишем и системный: приложение не может
                // спросить у службы доступности, куда она встала, а флаг на узле
                // диктор выставляет не всегда (отсюда «нигде/неизвестно»). Системный
                // фокус идёт за диктором в большинстве случаев, и по нему видно, куда
                // перенос всё-таки дошёл.
                val sys = runCatching { describe(v.rootView.findFocus() ?: v.rootView) }.getOrNull()
                Diag.log(
                    v.context, "focus",
                    "ИТОГ: фокус на ${all.joinToString(" | ").ifEmpty { "нигде/неизвестно" }} " +
                        "(цель была ${describe(v)}; системный фокус: ${sys ?: "?"})",
                )
            }
        }, 250)
    }

    /** ВСЕ узлы, которые сообщают о доступностном фокусе (28.09.2026).
     *
     *  Нужно, чтобы отличить настоящий уход фокуса от нашего же лога: диктор,
     *  переезжая, не всегда снимает флаг с прежнего узла, а поиск «первого
     *  попавшегося» в порядке дерева показывал бы старую строку. Если в строке
     *  журнала два имени — фокус ушёл по-настоящему; если одно — и это цель, значит
     *  всё в порядке. */
    private fun a11yFocusedAll(root: View): List<String> {
        val out = ArrayList<String>(2)
        fun walk(v: View) {
            if (v.isAccessibilityFocused()) out.add(describe(v))
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    /** Наблюдение без вмешательства (эксперимент L1, msg1553): записать, где через
     *  паузу окажется accessibility-фокус, ничего не перенося. */
    fun observeFocusSettle(v: View) {
        if (v.isShown) scheduleSettleLog(v)
    }

    /** Книга прокручена в видимую область. На клавиатуре продолжаем с неё,
     *  а при касании оставляем выбор строки скринридеру. */
    fun a11yFocusBook(v: View): Boolean {
        if (!v.isShown) return false
        a11yFocus(v)
        return true
    }

    /** Текущее место accessibility-фокуса в дереве [root] — для наблюдения без
     *  вмешательства (L1b, msg1565): записать, где Jieshuo осел сам. */
    fun focusedNow(root: View): String? = a11yFocusedDesc(root)

    /** Наблюдение без вмешательства по таймеру (эксперимент L1-каталог, msg1573):
     *  через [delayMs] записать, где осел accessibility-фокус. Ничего не переносим —
     *  только фиксируем результат. */
    fun observeFocusAfter(root: View, what: String, delayMs: Long = 1200) {
        root.postDelayed({
            val f = a11yFocusedDesc(root)
            Diag.log(root.context, "focus", "L1K ИТОГ($what): фокус на ${f ?: "нигде/неизвестно"}")
        }, delayMs)
    }

    private fun a11yFocusedDesc(root: View): String? {
        if (root.isAccessibilityFocused()) return describe(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                a11yFocusedDesc(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** Короткое имя [v] для лога: id из ресурсов + текст + contentDescription. */
    private fun describe(v: View): String {
        val id = runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull()
        val txt = (v as? TextView)?.text?.toString()
        val cd = v.contentDescription?.toString()
        val parts = listOfNotNull(id, txt, cd).map { it.trim() }.filter { it.isNotEmpty() }
        return (parts.joinToString("|") + "#" + Integer.toHexString(v.hashCode())).take(60)
    }

    /** Восстановить навигацию клавиатурой после пересоздания строк. */
    fun refocusAfterRebuild(root: View, target: View? = null) {
        root.postDelayed({
            var v: View? = target
            if (v == null || !v.isShown || !v.isFocusable) {
                v = if (root is ViewGroup) firstFocusable(root) else null
            }
            if (v != null && v.isShown) a11yFocus(v)
        }, 350)
    }

    /**
     * Имя панели окна (28.09.2026, по документации Android).
     *
     * Диктор объявляет имя панели сам — когда панель появляется или меняется.
     * Это и есть штатный способ назвать экран; раньше мы ради имени окна уводили
     * фокус на заголовок (msg1666), а это лишний перенос: где встать в новом окне,
     * решает служба доступности. Теперь имя даёт само окно, а фокус остаётся там,
     * куда его поставила система.
     */
    fun namePane(root: View, title: CharSequence?) {
        if (title.isNullOrBlank()) return
        runCatching { ViewCompat.setAccessibilityPaneTitle(root, title) }
        // Пишем в журнал: по этой строке видно, ЧТО мы дали диктору как имя экрана.
        // Озвучку услышать мы не можем (её делает служба доступности), но проверить,
        // дали ли мы имя вовсе, надо — иначе не отличить «мы не сказали» от
        // «диктор панельные имена не читает».
        Diag.log(root.context, "a11y", "имя панели: $title")
    }

    /** Заголовок остаётся доступным в обычном порядке обхода. */
    fun focusHeader(v: View, delayMs: Long = 550) {
        if (!v.isFocusable) v.isFocusable = true
        // msg2296 (законы TalkBack): чтобы заголовок был КАНДИДАТОМ на фокус,
        // focusable мало — TalkBack по «правилу первенства» садится на первую
        // кнопку окна (⋮/Назад), а перенос на «пассивный» текст отклоняет.
        // screenReaderFocusable делает текст полноправной целью (в layout это же
        // стоит атрибутом с первого кадра; здесь — страховка на всех API).
        v.markAccessibilityHeading()
        v.postDelayed({
            if (v.isShown) a11yFocus(v)
        }, delayMs)
    }

    /** Полный выход из приложения (msg1278): гасим службу чтения и закрываем
     *  всю задачу — нижележащие экраны до-finish'атся своими onDestroy. Общий
     *  для окон: «⋮ Ещё» Библиотеки, Каталога и Настроек.
     *
     *  msg1770: finishAffinity закрывает окна, но ПРОЦЕСС и задача остаются
     *  живыми — повторный запуск «возвращается» в живой сеанс (полку), и старт
     *  в последней книге (работает на холодном старте, msg1739) не наступает.
     *  Поэтому после закрытия окон гасим и процесс — с паузой, чтобы async-
     *  запись настроек/места чтения (prefs.apply) успела доехать до диска. */
    fun exitApp(from: Activity) {
        MediaSessionService.stop(from)
        from.finishAffinity()
        from.window?.decorView?.postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 400)
    }
}
