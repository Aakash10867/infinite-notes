package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.aakash.infinitenotes.core.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/** The stars button's answers, in the same place as the notes of a lecture: down the right side, next to the page they are about. */
@SuppressLint("ViewConstructor")
class AssistPanel(private val act: MainActivity, private val host: FrameLayout, private val page: PageView, private val store: Store, private val task: Task, private val picked: List<Item>?, private val shot: android.graphics.Bitmap?, private val closed: () -> Unit) : LinearLayout(act) {
    enum class Task(val label: String, val icon: Int) { FORMAT("Auto format", R.drawable.ic_text_page), SUMMARY("Summarise", R.drawable.ic_summary), SPELLING("Spelling and grammar", R.drawable.ic_spelling), TRANSLATE("Translate", R.drawable.ic_translate), ASK("Ask this note", R.drawable.ic_ask) }

    private val note = page.note; private val set = Prefs.get(act); private val brain = Assist(act.applicationContext, note)
    private val here = page.stack?.let { it.pages[page.current].id }; private val many = (page.stack?.pages?.size ?: 1) > 1
    private var whole = task == Task.SUMMARY && many || task == Task.ASK
    private var second = false
    /** Translated as running text, not as a page that looks the same. */
    private var plain = false
    private val chips = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), 0, px(16), 0) }
    private val body = LinearLayout(act).apply { orientation = VERTICAL; setPadding(0, px(4), 0, px(28)) }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(18)); addView(body) }
    private val foot = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), px(6), px(10), px(12)) }
    private val rows = LessonView(act, {}, {}, {}, {}, {})
    private val wide get() = minOf(px(430), (host.width * .6f).toInt())
    private var turn = 0
    private var open = true

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF171717.toInt()); isClickable = true; elevation = 10 * dp; contentDescription = "Assist panel"
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), 0, px(8), 0); addView(ImageView(act).apply { setImageResource(R.drawable.ic_stars); imageTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, LayoutParams(px(20), px(20)).apply { marginEnd = px(10) }); addView(act.label(task.label, 17f, bold = true), LayoutParams(0, -2, 1f))
            if (task == Task.ASK) addView(act.iconButton(R.drawable.ic_trash, "Clear the chat", Ui.SOFT, 40, 11) { talk.clear(); keep(); chat() }); addView(act.iconButton(R.drawable.ic_close, "Close assist", Ui.TEXT, 40, 11) { close() }) }, LayoutParams(-1, px(58)))
        addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LayoutParams(-1, -2)); addView(scroll, LayoutParams(-1, 0, 1f)); addView(foot, LayoutParams(-1, -2))
        // The keyboard lies over the window, so the panel makes room for it itself.
        if (Build.VERSION.SDK_INT >= 30) viewTreeObserver.addOnGlobalLayoutListener { val i = host.rootWindowInsets ?: return@addOnGlobalLayoutListener; val k = (i.getInsets(WindowInsets.Type.ime()).bottom - i.getInsets(WindowInsets.Type.systemBars()).bottom).coerceAtLeast(0); if (paddingBottom != k) { setPadding(0, 0, 0, k); post { if (task == Task.ASK) scroll.fullScroll(View.FOCUS_DOWN) } } }
    }

    fun open(area: FrameLayout) { area.addView(this, FrameLayout.LayoutParams(wide, -1, Gravity.END)); translationX = wide.toFloat(); animate().translationX(0f).setDuration(320).setInterpolator(Ui.EASE).start(); if (task == Task.ASK) { load(); chat(); ask() } else start() }
    fun close(now: Boolean = false) { if (!open) return; open = false; turn++; act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); closed(); if (now) { (parent as? ViewGroup)?.removeView(this); return }; animate().translationX(width.toFloat()).setDuration(240).setInterpolator(Ui.EASE).withEndAction { (parent as? ViewGroup)?.removeView(this) }.start() }

    // ---------------------------------------------------------------- pieces

    private fun chip(t: String, on: Boolean, menu: Boolean = false, f: (View) -> Unit) = chips.addView(act.label(if (menu) "$t  ▾" else t, 14f, if (on) Ui.TEXT else Ui.SOFT, on).apply { gravity = Gravity.CENTER; contentDescription = t; setPadding(px(14), 0, px(14), 0); background = Ui.ripple(Ui.round(if (on) 0xFF3A4A70.toInt() else 0xFF2A2A2D.toInt(), 17 * dp), 17 * dp); setOnClickListener(f) }, LayoutParams(-2, px(34)).apply { marginEnd = px(8); topMargin = px(2); bottomMargin = px(8) })
    private fun button(t: String, icon: Int, main: Boolean = false, f: () -> Unit) = foot.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = "$t assist"; background = Ui.ripple(if (main) Ui.round(0xFF3E7BFA.toInt(), 24 * dp) else null, 24 * dp); springy(.96f)
        addView(ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, LayoutParams(px(18), px(18)).apply { marginEnd = px(8) }); addView(act.label(t, 15f, bold = true).apply { maxLines = 1 }); setOnClickListener { f() } }, LayoutParams(0, px(48), if (main) 1.5f else 1f).apply { marginStart = px(3); marginEnd = px(3) })
    private fun word(t: String, color: Int = Ui.SOFT) = act.label(t, 15f, color).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f); setPadding(px(34), px(44), px(34), px(10)) }
    private fun waiting() = FrameLayout(act).apply { contentDescription = "Working"; setPadding(px(20), px(10), px(20), 0); addView(ReadSheet.Shimmer(act), FrameLayout.LayoutParams(-1, px(130))) }
    private fun copy(t: String) { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Notes", t)); act.say("Copied") }

    /** Works off the main thread; an answer that is no longer wanted is dropped. */
    private fun <T> work(f: () -> T, done: (T) -> Unit) { val mine = ++turn; body.removeAllViews(); foot.removeAllViews(); body.addView(waiting())
        thread(name = "assist") { val got = runCatching(f); post { if (!open || turn != mine) return@post; body.removeAllViews(); got.onSuccess(done).onFailure { android.util.Log.e("AI", "assist", it); body.addView(word((it as? Trouble)?.message ?: "This didn't work")); button("Try again", R.drawable.ic_redo) { start() } } } } }

    // ---------------------------------------------------------------- the tasks

    private fun scope() = if (picked != null) Assist.Scope(picked = picked, shot = shot) else if (whole || here == null) Assist.Scope() else Assist.Scope(page = here)
    private fun start() {
        chips.removeAllViews()
        if (picked != null) chip("Selection", true) {} else if (many) { chip("This page", !whole) { if (whole) { whole = false; start() } }; chip(if (task == Task.TRANSLATE) "All pages" else "Whole note", whole) { if (!whole) { whole = true; start() } } }
        val s = scope()
        when (task) {
            Task.SUMMARY -> { chip("Short", !second) { if (second) { second = false; start() } }; chip("Detailed", second) { if (!second) { second = true; start() } }; val long = second; work({ brain.summary(s, long) }) { show(it, if (long) "Detailed summary" else "Summary") } }
            Task.FORMAT -> { chip("Notes", !second) { if (second) { second = false; start() } }; chip("Meeting", second) { if (!second) { second = true; start() } }; val m = second; work({ brain.order(s, m) }) { show(it, "") } }
            Task.SPELLING -> work({ brain.slips(s) }) { slips(it) }
            Task.TRANSLATE -> { chip(set.language, true, menu = true) { v -> Panel.menu(host, v, Assist.LANGUAGES.map { l -> Choice(l, checked = l == set.language) { set.language = l; start() } }) }; if (picked == null) chip("Text only", plain) { plain = !plain; start() }; translate(s) }
            Task.ASK -> Unit
        }
    }

    private fun show(l: List<Lesson.Line>, title: String) {
        body.addView(rows.still(l, wide)); scroll.scrollTo(0, 0)
        button("Copy", R.drawable.ic_copy) { copy(Lesson.plain(l)) }
        if (picked != null) button("Replace", R.drawable.ic_restore) { if (page.replace(picked, Lesson.plain(l))) { act.snack("Replaced", "Undo") { page.undo() }; close() } else act.say("The selection is gone") }
        button(if (picked == null) "Add to note" else "Add", R.drawable.ic_plus, true) { add(l, title) }
    }
    private fun add(l: List<Lesson.Line>, title: String) { val p = page.addLesson(title, "", l, emptyMap()); close(); page.goTo(p); act.snack("Added", "Undo") { page.takeBack(p) } }

    private fun slips(all: List<Assist.Slip>) {
        if (all.isEmpty()) { body.addView(ImageView(act).apply { setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(0xFF5CC46B.toInt()) }, LayoutParams(px(46), px(46)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(50) }); body.addView(word("No mistakes found").apply { setPadding(px(30), px(14), px(30), 0) }); return }
        val left = ArrayList(all); val views = HashMap<Assist.Slip, View>(); val order = page.stack?.pages?.map { it.id }
        fun gone(s: Assist.Slip) { left.remove(s); views[s]?.let { v -> v.animate().alpha(0f).translationX(60 * dp).setDuration(180).withEndAction { body.removeView(v); if (left.isEmpty() && body.childCount == 0) { foot.removeAllViews(); slips(emptyList()) } else if (left.none { it.item != null }) foot.removeAllViews() }.start() } }
        /** Several corrections in one box follow each other. */
        fun fix(l: List<Assist.Slip>) { val new = HashMap<String, String>(); val now = page.scene.items.associateBy { it.id }
            for (s in l) { val id = s.item ?: continue; val t = new[id] ?: now[id]?.text ?: continue; Answers.mend(t, s.fix.wrong, s.fix.right)?.let { new[id] = it } }
            // A changed box is a new thing with a new name; the corrections still to come follow it there.
            if (page.retype(new) { a, b -> left.indices.forEach { n -> if (left[n].item == a) { val s = left[n]; val c = Assist.Slip(s.fix, b, s.page); views[c] = views.remove(s)!!; left[n] = c } } }) act.snack(if (l.size == 1) "Corrected" else "${l.size} corrected", "Undo") { page.undo() } }
        for (s in all) { val v = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.ripple(Ui.round(0xFF232326.toInt(), 14 * dp), 14 * dp); setPadding(px(14), px(11), px(8), px(11)); contentDescription = "Mistake ${s.fix.wrong}"
            addView(LinearLayout(act).apply { orientation = VERTICAL
                val t = SpannableStringBuilder(s.fix.wrong); t.setSpan(StrikethroughSpan(), 0, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); t.setSpan(ForegroundColorSpan(0xFFFF7D73.toInt()), 0, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); val a = t.length; t.append("   ").append(s.fix.right.ifEmpty { "(leave out)" }); t.setSpan(ForegroundColorSpan(0xFF5CC46B.toInt()), a, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); t.setSpan(StyleSpan(android.graphics.Typeface.BOLD), a, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                addView(act.label("", 16f).apply { text = t }); val n = s.page?.let { p -> order?.indexOf(p) } ?: -1; addView(act.label(listOfNotNull(s.fix.why.ifEmpty { null }, if (n >= 0 && many) "page ${n + 1}" else null, if (s.item == null) "handwriting" else null).joinToString("  ·  "), 13f, Ui.SOFT), LayoutParams(-2, -2).apply { topMargin = px(2) }) }, LayoutParams(0, -2, 1f))
            if (s.item != null) addView(act.iconButton(R.drawable.ic_check, "Correct ${s.fix.wrong}", 0xFF5CC46B.toInt(), 42, 10) { val now = left.find { it.fix === s.fix } ?: return@iconButton; fix(listOf(now)); gone(left.find { it.fix === s.fix } ?: now) })
            setOnClickListener { val now = left.find { it.fix === s.fix } ?: s; store.hits(note, s.fix.wrong) { h -> val k = h.indexOfFirst { it.sound == null && (now.item != null && it.item == now.item || now.item == null && it.page == s.page) }.let { if (it < 0) h.indexOfFirst { x -> x.sound == null } else it }; if (k >= 0) page.show(h.filter { it.sound == null }, h.filter { it.sound == null }.indexOf(h[k])) else order?.indexOf(s.page)?.takeIf { it >= 0 }?.let(page::goTo) } } }
            views[s] = v; body.addView(v, LayoutParams(-1, -2).apply { setMargins(px(12), px(4), px(12), px(4)) }) }
        if (all.any { it.item != null }) button("Correct all", R.drawable.ic_check, true) { val l = left.filter { it.item != null }; fix(l); l.map { x -> left.find { it.fix === x.fix } ?: x }.forEach { gone(it) } }
    }

    private fun translate(s: Assist.Scope) { val to = set.language
        // Typed boxes are translated where they stand.
        if (picked != null && picked.all { it.typed }) { work({ brain.boxes(picked, to) }) { m -> val l = picked.mapNotNull { m[it.id] }.map { Lesson.Line(0, Lesson.Kind.TEXT, it) }; body.addView(rows.still(l, wide)); button("Copy", R.drawable.ic_copy) { copy(l.joinToString("\n\n") { it.text }) }; button("Add", R.drawable.ic_plus) { add(l, "") }
            button("Replace", R.drawable.ic_restore, true) { if (page.retype(m)) { act.snack("Replaced", "Undo") { page.undo() }; close() } else act.say("The selection is gone") } }; return }
        if (picked != null || plain) { work({ brain.translate(s, to) }) { show(it, "") }; return }
        val mine = ++turn; body.removeAllViews(); foot.removeAllViews(); body.addView(waiting()); val made = ArrayList<Assist.Sheet>(); val at = here
        thread(name = "translate") { val got = runCatching {
            val n = brain.full(); val ids = if (s.whole) n.pages.map { it.id }.filter { brain.printed(n, it) }.take(60) else listOfNotNull(s.page).filter { brain.printed(n, it) }
            for ((k, id) in ids.withIndex()) { if (!open || turn != mine) return@thread; val x = brain.sheet(n, id, to) ?: continue
                post { if (open && turn == mine) { made.add(x); body.addView(ImageView(act).apply { contentDescription = "Translated page ${made.size}"; setImageBitmap(x.picture); adjustViewBounds = true; background = Ui.round(-1, 6 * dp); clipToOutline = true; setOnClickListener { Viewer.show(host, x.picture) } }, body.childCount - 1, LayoutParams(-1, -2).apply { setMargins(px(14), px(4), px(14), px(10)) }); if (ids.size > 1) count(k + 1, ids.size) } } }
            // Nothing printed, or nothing that can be put back in its place: the words themselves.
            if (ids.isEmpty()) brain.translate(s, to) else null }
            post { if (!open || turn != mine) return@post
                got.onFailure { android.util.Log.e("AI", "translate", it) }; val e = got.exceptionOrNull(); body.removeViewAt(body.childCount - 1)
                if (made.isNotEmpty()) { if (e != null) act.say((e as? Trouble)?.message ?: "Not every page could be translated"); placeSheets(made, to, s.whole, at) }
                else if (e != null) { body.addView(word((e as? Trouble)?.message ?: "This couldn't be translated")); button("Try again", R.drawable.ic_redo) { start() } }
                else if (got.getOrNull() != null) show(got.getOrNull()!!, "") else work({ brain.translate(s, to) }) { show(it, "") } } }
    }
    private fun count(n: Int, all: Int) { chips.findViewWithTag<View>("count")?.let { chips.removeView(it) }; if (n < all) chips.addView(act.label("$n / $all", 13.5f, Ui.SOFT).apply { tag = "count" }) }
    private fun placeSheets(l: List<Assist.Sheet>, to: String, all: Boolean, at: String?) = button(if (all) "Save as a new note" else "Add after this page", if (all) R.drawable.ic_notes else R.drawable.ic_plus, true) {
        foot.removeAllViews(); thread { val pages = runCatching { brain.save(l) }.onFailure { android.util.Log.e("AI", "saving", it) }.getOrNull(); act.runOnUiThread { if (pages == null) act.say("This couldn't be saved")
            else if (all) store.title(note) { t, _, f -> val id = store.create(PAGED, "${t.ifEmpty { "Note" }} ($to)", f, pages, view = page.view); close(); act.snack("Saved as a new note", "Open") { act.visit(id, 0) } }
            else if (page.note == note) { page.stack?.pages?.indexOfFirst { it.id == at }?.takeIf { it >= 0 }?.let { page.addSheets(pages, it + 1) }; close(); act.snack("Added", "Undo") { page.undo() } } } } }

    // ---------------------------------------------------------------- asking

    private class Said(val q: String, val a: String, val notes: Map<Int, Pair<String, String>>)
    private val talk = ArrayList<Said>()
    private val kept = act.getSharedPreferences("asked", Context.MODE_PRIVATE)
    private var everywhere = false
    private val field = EditText(act)

    private fun load() { talk.clear(); runCatching { val a = JSONArray(kept.getString(note, "[]")); for (n in 0 until a.length()) a.getJSONObject(n).let { j -> val m = j.optJSONObject("n"); talk.add(Said(j.getString("q"), j.getString("a"), m?.keys()?.asSequence()?.associate { k -> k.toInt() to m.getJSONArray(k).let { it.getString(0) to it.getString(1) } } ?: emptyMap())) } } }
    private fun keep() { val a = JSONArray(); for (s in talk.takeLast(20)) a.put(JSONObject().put("q", s.q).put("a", s.a).put("n", JSONObject().apply { for ((k, v) in s.notes) put("$k", JSONArray().put(v.first).put(v.second)) })); kept.edit().putString(note, a.toString()).apply() }

    private fun chat() {
        chips.removeAllViews(); chip("This note", !everywhere) { if (everywhere) { everywhere = false; chat() } }; chip("All notes", everywhere) { if (!everywhere) { everywhere = true; chat() } }
        body.removeAllViews(); for (s in talk) { bubble(s.q); answer(s) }
        if (talk.isEmpty()) { body.addView(ImageView(act).apply { setImageResource(R.drawable.ic_ask); imageTintList = ColorStateList.valueOf(0xFF4A4A4F.toInt()) }, LayoutParams(px(54), px(54)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(40); bottomMargin = px(22) })
            for (q in if (everywhere) listOf("What do my notes say about risk?", "Compare this topic across my subjects") else listOf("Explain this page simply", "What could the exam ask?", "Quiz me")) body.addView(act.label(q, 15f).apply { gravity = Gravity.CENTER; contentDescription = q; setPadding(px(18), 0, px(18), 0); background = Ui.ripple(Ui.round(0xFF26262A.toInt(), 21 * dp), 21 * dp); setOnClickListener { send(q) } }, LayoutParams(-2, px(42)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(9) }) }
        down()
    }
    private fun down() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    private fun bubble(q: String) = body.addView(act.label(q, 15.5f).apply { background = Ui.round(0xFF2F4470.toInt(), 18 * dp); setPadding(px(15), px(9), px(15), px(10)); maxWidth = (wide * .82f).toInt(); setLineSpacing(0f, 1.15f) }, LayoutParams(-2, -2).apply { gravity = Gravity.END; setMargins(px(30), px(16), px(16), px(8)) })
    private fun answer(s: Said) {
        rows.cite = { tag -> source(s, tag) }
        rows.called = { tag -> Answers.sources(tag).joinToString(", ") { x -> val from = s.notes[x.note]?.second?.let { t -> (if (t.length > 16) t.take(15) + "…" else t) + " " } ?: ""; from + if (x.lecture > 0) (if (x.at >= 0) Talk.clock(x.at) else "Lecture ${x.lecture}") else if (x.page > 0) "p${x.page}" else "" }.trim() }
        val l = Lesson.loose(s.a).map { x -> if (x.kind == Lesson.Kind.MATHS || x.kind == Lesson.Kind.FLOW || x.kind == Lesson.Kind.GRAPH) x else Lesson.Line(0, x.kind, Maths.tidy(x.text).replace("\\[", "\\(").replace("\\]", "\\)")) }
        body.addView(rows.still(l, wide)); rows.cite = null; val clean = l.map { Lesson.Line(0, it.kind, Answers.untag(it.text)) }
        body.addView(LinearLayout(act).apply { setPadding(px(10), 0, 0, 0); addView(act.iconButton(R.drawable.ic_copy, "Copy answer", Ui.SOFT, 36, 9) { copy(Lesson.plain(clean)) }); addView(act.iconButton(R.drawable.ic_plus, "Add answer to note", Ui.SOFT, 36, 8) { val p = page.addLesson(s.q, "", clean, emptyMap()); act.snack("Added", listOf("Open" to { close(); page.goTo(p) }, "Undo" to { page.takeBack(p) })) }) })
    }
    /** Goes to where an answer comes from. */
    private fun source(s: Said, tag: String) { val all = Answers.sources(tag); fun go(x: Answers.Source) { val other = s.notes[x.note]?.first
            if (other != null && other != note) { close(); act.visit(other, x.page - 1) } else if (x.lecture > 0) { close(); act.sounds.hear(x.lecture - 1, x.at.coerceAtLeast(0)) } else page.stack?.let { st -> if (x.page - 1 in st.pages.indices) page.goTo(x.page - 1) } }
        if (all.size == 1) go(all[0]) else if (all.isNotEmpty()) Panel.menu(host, this, all.map { x -> Choice((s.notes[x.note]?.second?.plus("  ") ?: "") + if (x.lecture > 0) "Lecture ${x.lecture}" else "Page ${x.page}") { go(x) } }) }

    private fun ask() {
        field.apply { hint = "Ask anything"; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 16f; background = null; contentDescription = "Question"; maxLines = 4; imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT; setHorizontallyScrolling(false); setPadding(px(18), px(10), px(4), px(10)); setOnEditorActionListener { _, _, _ -> send(text.toString()); true } }
        foot.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xFF2A2A2D.toInt(), 24 * dp); addView(field, LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_up, "Send", Ui.TEXT, 40, 9) { send(field.text.toString()) }.apply { background = Ui.ripple(Ui.oval(0xFF3E7BFA.toInt()), 20 * dp) }, LayoutParams(px(38), px(38)).apply { setMargins(px(4), px(5), px(5), px(5)) }) }, LayoutParams(-1, -2))
    }
    private var busy = false
    private fun send(t: String) { val q = t.trim(); if (q.isEmpty() || busy) return; busy = true; field.setText(""); if (talk.isEmpty()) body.removeAllViews(); bubble(q); val wait = waiting(); body.addView(wait); down(); val mine = ++turn; val before = talk.map { it.q to it.a }; val all = everywhere; page.save()
        val now = page.stack?.let { it.pages[page.current].id }
        thread(name = "ask") { val got = runCatching { brain.ask(q, before, now, all) }
            post { busy = false; if (!open || turn != mine) return@post; body.removeView(wait); val top = body.getChildAt(body.childCount - 1)
                got.onSuccess { a -> val s = Said(q, a.text, a.notes); talk.add(s); keep(); answer(s) }.onFailure { android.util.Log.e("AI", "ask", it); body.addView(word((it as? Trouble)?.message ?: "This didn't work").apply { setPadding(px(30), px(16), px(30), px(16)) }); field.setText(q) }
                scroll.post { scroll.smoothScrollTo(0, top.top - px(8)) } } } }
}
