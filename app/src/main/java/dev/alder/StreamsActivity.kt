package dev.alder

import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

// Finds the sources for one video. Normally it picks one and hands the player a short list to fall back on, so Play
// is one click; with "pick" (held OK on Play, or after three sources failed) it lists them all.
internal fun readyStreams(answers: Array<List<Stream>?>, allowGaps: Boolean): List<Stream> =
    (if (allowGaps) answers.asList() else answers.takeWhile { it != null }).flatMap { it.orEmpty() }

private const val PICKED_REQUEST = 1 // a source picked here plays; it comes back with a message if it and the automatic ones failed

class StreamsActivity : Screen() {
    private val sourcesTint by lazy { intent.getIntExtra("highlightTint", 0) }
    private val pick by lazy { intent.getBooleanExtra("pick", false) || Settings.alwaysList(this) }

    /** Watch Together: the list in pick mode, to choose the file a room will watch ([FilePick.kt]); the same rows as ever. */
    private val together by lazy { intent.getBooleanExtra("together", false) && RoomUi.available }
    private var roomMovie: RoomMovie? = null
    private val replacing by lazy { together && intent.getBooleanExtra("roomReplace", false) }
    private val togetherSteps = { showStep() }
    private var stepCard: Dialog? = null
    private var stepFor: RoomStep? = null
    private val forMovie by lazy { intent.getBooleanExtra(ANOTHER_MOVIE, false) } // Choose Another Movie's list, for the movie its host chose
    private var answering = false // the room has this list's file (a step showed): its answer, the step back to null, is the lobby
    private var pickFor: RoomMoviePicker.Step? = null // the picker's step its card is for
    private var lastPicked: Stream? = null

    private val asAddonWrites by lazy { Settings.addonText(this) }
    private lateinit var audioPill: Pill
    private var original: String? = null
    private var audio: String? = null
    private var viewerPickedAudio = false
    private var rowsShown: LinearLayout? = null
    private var messageLine: TextView? = null // the line at the top of the list saying why it is listed
    private var failedLine: TextView? = null // above the list, never scrolled away: the source picked here failed ([onActivityResult])
    private val playing by lazy { intent.getStringExtra("playing")?.takeIf { it.isNotEmpty() } } // Change Stream's source now
    private val playingFile by lazy { intent.getStringExtra("playingFile")?.takeIf { it.isNotEmpty() } }

    /** The one source the player has open: the row with its link, else (a link signed per request) its file name and size. */
    private fun playingOf(shown: List<Stream>) = shown.firstOrNull { playing != null && it.playKey() == playing }
        ?: shown.firstOrNull { playingFile != null && it.fileKey() == playingFile }
    private val preferredAudio by lazy { Settings.preferredAudio(this, intent.getStringExtra("id")) }
    private val multiAudioLabel by lazy { getString(R.string.streams_tag_multi_audio) }
    private val qualityWidth by lazy {
        val label = text(R.string.streams_auto, BODY, bold = true)
        val widest = maxOf(label.paint.measureText("1080p"), label.paint.measureText(label.text.toString()))
        maxOf(dp(58), ceil(widest).toInt() + dp(6))
    }
    private var stopped = false

    override fun onStart() {
        super.onStart()
        stopped = false
    }

    override fun onStop() {
        stopped = true
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (replacing && (RoomUi.actions as? RoomAdapter)?.picking != true) return finish()
        val key = authKey ?: return finish()
        val type = intent.getStringExtra("type") ?: "movie"
        val videoId = intent.getStringExtra("videoId")!!
        val languages = StreamsResolver.automaticLanguages(this, intent.getStringExtra("id"))
        if (!pick && languages.isNotEmpty()) {
            // The ordered retry queue stays in the player so large add-on lists never go through an Intent.
            startActivity(Intent(this, PlayerActivity::class.java).putExtras(intent).apply { removeExtra("sources") })
            return finish()
        }
        val name = intent.getStringExtra("name") ?: ""
        original = savedInstanceState?.getString("original")
        viewerPickedAudio = savedInstanceState?.containsKey("audio") == true
        audio = savedInstanceState?.getString("audio")
        val episode = intent.getStringExtra("episode") ?: intent.getStringExtra("label")?.removePrefix(name)?.trim(' ', '·')
        val where = episode?.split("·")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val runtime = intent.getStringExtra("runtime")?.takeIf { it.isNotBlank() }?.let(::runtime)
        val info = column(Gravity.START).apply {
            if (together) {
                addView(text(R.string.room_choose_file, SERIF_TITLE, bold = true))
                return@apply
            }
            val episodeTitle = where.drop(1).joinToString(" · ").takeIf { it.isNotBlank() }
            addView(text(episodeTitle ?: name, SERIF_TITLE, bold = true).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END // a long name at Large wraps rather than cut (tv-second)
            })
            val subtitle = factsLine(name.takeIf { episodeTitle != null }, where.firstOrNull(), runtime)
            if (subtitle.isNotEmpty()) addView(text(subtitle, SMALL, bold = true, color = TEXT_2).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
        }
        audioPill = filterPill(getString(R.string.tab_audio), SMALL, padDp = 12, gapDp = 6)
        val header = LinearLayout(this).apply {
            minimumHeight = dp(64)
            gravity = Gravity.CENTER_VERTICAL
            addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            audioPill.view.visibility = View.GONE
            audioPill.view.minimumHeight = dp(30)
            addView(audioPill.view, wrap().apply { marginStart = dp(16) })
        }
        val rows = column(Gravity.START)
        rowsShown = rows
        val playbackMessage = intent.getStringExtra("message")
        val status = text(playbackMessage ?: getString(R.string.finding_sources), BODY, color = TEXT_2).onArt()
        rows.addView(status, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(12); topMargin = dp(12) })
        val scroll = object : PillScrollView(this, leftEdge = true, insetDp = 0) {
            override fun getTopFadingEdgeStrength() = super.getTopFadingEdgeStrength() * 20f / 28f
        }.apply {
            setPadding(dp(16), 0, 0, 0) // The pill sits inside the left rim, clear of the row highlight.
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28))
            addView(rows)
        }
        val art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        val still = intent.getStringExtra("still")
        val backArt = intent.getStringExtra("background") ?: plainPoster(intent.getStringExtra("id").orEmpty(), intent.getStringExtra("poster"))
        // A place to resume means it's started: the player passes on the extras it was opened with, when it may not have been.
        val blurStill = intent.getBooleanExtra("blurStill", false) && intent.getLongExtra("resumeAt", 0L) <= 0L
        Images.load(still ?: backArt, art, resources.displayMetrics.widthPixels, orElse = backArt.takeIf { still != null },
            look = if (blurStill && still != null) Images.blurred else null) {
            art.enter().alpha(.30f).start()
        }
        setContentView(HighlightLayout(this).apply {
            highlightTint = sourcesTint
            setBackgroundColor(BASE)
            addView(art, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xE00E0C0A.toInt(), 0x8C0E0C0A.toInt(), 0x660E0C0A))
            }, FrameLayout.LayoutParams(-1, -1))
            val panel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = pickerSurface()
                elevation = dp(10).toFloat()
                // D33: 24 dp inside the panel; the rows' highlight starts there and their words 12 dp further in.
                setPadding(dp(8), dp(24), dp(24), dp(24))
                addView(header, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(28) })
                addView(View(context).apply { setBackgroundColor(GLASS_EDGE) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply { leftMargin = dp(16) })
                addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            // The app's Large setting already scales dp. These are the mock's widths at the normal density.
            val scale = Settings.uiScale(context)
            val density = resources.displayMetrics.density / scale
            val panelWidth = (density * (if (scale > 1f) 620 else 550) * resources.configuration.fontScale.coerceAtLeast(1f)).toInt()
            val room = resources.displayMetrics.widthPixels
            val margin = (PAD * density).toInt()
            addView(panel, FrameLayout.LayoutParams(if (asAddonWrites) room * 80 / 100 else minOf(panelWidth, room - 2 * margin), -2).apply {
                setMargins(margin, (27 * density).toInt(), 0, (27 * density).toInt())
            })
            addView(TextClock(this@StreamsActivity).apply {
                format12Hour = "h:mm a"; format24Hour = "HH:mm"
                textSize = SMALL; setTextColor(TEXT_2)
                typeface = text("", SMALL).typeface // ChadFlix: Inter, not the system font
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(36); rightMargin = dp(PAD)
            })
        })
        val tv = Device.of(this)
        if (together) { roomMovie = RoomUi.movie; RoomUi.listen(togetherSteps) }

        // Start the bounded TMDb lookup alongside source discovery. Automatic playback never waits for it.
        var originalReady = original != null
        var showWhenOriginalReady: (() -> Unit)? = null
        fun loadOriginal() {
            background({ Tmdb.originalLanguage(intent.getStringExtra("id").orEmpty(), type) }) {
                original = it.getOrNull()
                originalReady = true
                showWhenOriginalReady?.invoke()
                showWhenOriginalReady = null
            }
        }
        if (pick && !originalReady) loadOriginal()
        val lenders = Profiles.streamLenders(this)
        var lenderFailure: Failure? = null
        // Asks every add-on again (a fixed connection, or an add-on set up again on the phone); a source found plays.
        fun tryAgain() {
            val again = pill(R.string.action_try_again).apply { setOnClickListener { recreate() } }
            rows.addView(again, wrap().apply { marginStart = dp(12); topMargin = dp(16); bottomMargin = dp(12) })
            again.requestFocus()
        }
        background({
            val own = Stremio.addons(key).filter { it.providesStreams }
            val lentAnswers = lenders.map { lender ->
                runCatching { (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable } }
            }
            lenderFailure = lentAnswers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let(::failureOf)
            val lent = lentAnswers.flatMap { it.getOrDefault(emptyList()) }
            // Whether any stream add-on is installed besides Stremio's own (Local Files has a stream resource): if so, none
            // of them knows this kind of title.
            StreamsResolver.mergeStreamAddons(own, lent, type, videoId) to
                (own.any { !it.official } || lent.isNotEmpty())
        }) { result ->
            val (addons, anyStreams) = result.getOrElse {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.ADD_ON, failure)
                status.text = failureMessage(R.string.streams_load_failed, failure)
                return@background tryAgain()
            }
            if (addons.isEmpty()) {
                // A shared profile's add-ons that couldn't be read: say that, not "no add-ons".
                status.text = lenderFailure?.let {
                    FailureLog.record(FailureLog.Operation.ADD_ON, it)
                    failureMessage(R.string.streams_load_failed, it)
                }
                    ?: getString(if (anyStreams) R.string.streams_none_for_kind else R.string.streams_no_addons)
                return@background tryAgain()
            }
            val answers = arrayOfNulls<List<Stream>>(addons.size)
            // Why an add-on gave nothing to play, so an empty list can say so instead of blaming the TV.
            val failures = arrayOfNulls<Throwable>(addons.size)
            val torrents = IntArray(addons.size)
            val links = IntArray(addons.size)
            val uncached = IntArray(addons.size) // sources hidden because the debrid service hasn't downloaded them yet
            var started = false
            var listed = false
            var waitingForEarlier = false
            var eligible = emptyList<Stream>()
            var badged = emptyList<Stream>() // ranked without the last pick, so Best match stays put (A-035)
            var ordered = emptyList<Stream>()
            /** The list in the chosen audio language; Best match is the first within Settings' limits that's in it. */
            fun drawRows() {
                val selectedAudio = audio
                val shown = selectedAudio?.let { lang -> ordered.filter { streamSpeaks(it, lang, original) } } ?: ordered
                rows.removeAllViews()
                scroll.scrollTo(0, 0)
                val message = playbackMessage?.takeIf { failedLine == null } ?: getString(R.string.streams_no_preferred_audio).takeIf {
                    languages.isNotEmpty() && ordered.isNotEmpty() &&
                        eligible.none { stream -> languages.any { StreamsResolver.matchesAutomaticLanguage(stream, it) } }
                }
                messageLine = message?.let { messageText(it).also(rows::addView) }
                val names = addons.map { it.name }
                // Torrents count only for add-ons that gave nothing playable: "found only torrents" must be true.
                val torrents = IntArray(addons.size) { i ->
                    if (answers[i].orEmpty().any { it.isVideo && it.playableOn(tv) }) 0 else torrents[i]
                }
                fun speaks(s: Stream) = selectedAudio == null || streamSpeaks(s, selectedAudio, original)
                // Level 5, the host replacing its copy: its best copy of the cut most of the room can watch, in Best Match's place.
                val everyone = if (replacing) RoomUi.actions?.bestForEveryone()?.let { url -> shown.firstOrNull { it.url == url } } else null
                bestWords = if (everyone != null) R.string.streams_best_for_everyone else R.string.streams_best_match
                val best = everyone ?: badged.firstOrNull(::speaks)
                val resume = eligible.firstOrNull(::speaks) // the last pick, or its release, first: where the remote lands
                var focusTarget: View? = null
                val reasons = if (shown.isEmpty()) {
                    rows.addView(text(R.string.streams_none_playable, BODY, color = TEXT_2).onArt().apply {
                        setPadding(dp(12), dp(12), 0, 0)
                    })
                    val unplayable = answers.sumOf { a -> a.orEmpty().count { it.isVideo && !it.playableOn(tv) } }
                    noSourceReasons(names, failures, torrents, links, unplayable, sourceWords, uncached)
                } else {
                    var playingRow: View? = null
                    val nowPlaying = playingOf(shown)
                    // The add-on's own icons, said once above its rows (A-037; only in this mode, owner A-032).
                    if (asAddonWrites && shown.any { s -> ADDON_ICONS.any { it in s.description } }) rows.addView(messageText(getString(R.string.streams_icon_key)))
                    shown.forEach { stream ->
                        val now = stream === nowPlaying
                        val row = streamRow(stream, stream === best, now)
                        rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
                        if (focusTarget == null || stream === resume) focusTarget = row
                        if (now) playingRow = row
                    }
                    playingRow?.let { focusTarget = it } // Change Stream opens on the source playing
                    // Other add-ons can still give nothing (torrents without a debrid service, a refused key): say so
                    // under the list, or the viewer only sees that those add-ons are missing.
                    hiddenSourceReasons(names, failures, torrents, sourceWords)
                }
                reasons.forEach { line ->
                    // A-822: a plain sentence first; the add-on and what went wrong under it, at the label size.
                    val detail = line.indexOf('\n')
                    val shownLine = if (detail < 0) line else android.text.SpannableString(line).apply {
                        setSpan(android.text.style.AbsoluteSizeSpan(LABEL_SP.toInt(), true), detail + 1, length, 0)
                    }
                    rows.addView(text("", SMALL, color = TEXT_2).onArt().apply { text = shownLine; setPadding(dp(12), dp(8), dp(12), 0) },
                        LinearLayout.LayoutParams(-1, -2))
                }
                // The first add-on a phone can fix: it found only torrents (no debrid service yet) or refused its key.
                addons.indices.firstOrNull { i ->
                    addons[i].configureUrl != null && (failures[i]?.let(::refusedKey) ?: (torrents[i] > 0))
                }?.let { i -> setupCode(addons[i], torrentsOnly = failures[i] == null)?.let { rows.addView(it, LinearLayout.LayoutParams(-1, -2)) } }
                if (shown.isEmpty()) tryAgain() else focusTarget?.requestFocus()
            }
            fun showList() {
                listed = true
                val available = answers.flatMap { it.orEmpty() }.filter { it.isVideo && it.playableOn(tv) }
                eligible = rank(available, videoId).filter(::wanted)
                badged = StreamsResolver.rank(available, tv, Settings.displayHeight(this@StreamsActivity), null, null,
                    intent.getIntExtra("maxHeight", 0) > 0, StreamsResolver.preference(this@StreamsActivity)).filter(::wanted)
                ordered = sourcesBySize(available)
                fun display(keepRows: Boolean = false) {
                    if (isFinishing || isDestroyed) return
                    showLanguages(ordered, keepRows, ::drawRows)
                    if (!keepRows) drawRows()
                }
                if (ordered.isEmpty() || originalReady) display() else {
                    showWhenOriginalReady = { display() }
                    main.postDelayed({
                        if (!originalReady) {
                            display()
                            showWhenOriginalReady = { display(keepRows = true) }
                        }
                    }, 1_000)
                    if (!pick) loadOriginal()
                }
            }

            // Keep add-on order when earlier ones answer promptly; after 800 ms, a playable later answer can start.
            fun tryStart(allowGaps: Boolean = false) {
                if (started || pick || listed || stopped || isFinishing || isDestroyed) return
                val ready = readyStreams(answers, allowGaps)
                val best = rank(ready.filter { it.isVideo && it.playableOn(tv) && wanted(it) }, videoId)
                if (best.isEmpty() && answers.any { it == null }) return
                if (best.isEmpty()) return showList()
                started = true
                launchPlayer(JSONArray(best.take(TRY).map { it.toJson() }).toString())
                finish()
            }

            addons.forEachIndexed { i, addon ->
                background({ addon.streams(type, videoId, allowTorrents = supportsTorrentPlayback) }) { streams ->
                    streams.exceptionOrNull()?.let { e ->
                        val failure = if (refusedHere(addon.transportUrl, e)) LocalServerDown(e) else e
                        failures[i] = failure
                        FailureLog.record(FailureLog.Operation.ADD_ON, failureOf(failure))
                    }
                    torrents[i] = streams.getOrNull()?.torrents ?: 0
                    links[i] = streams.getOrNull()?.links ?: 0
                    // Owner: a source its debrid service has still to download is never listed or picked.
                    val playable = streams.getOrNull()?.playable.orEmpty()
                    answers[i] = StreamsResolver.filterUncached(playable)
                    uncached[i] = playable.size - answers[i]!!.size
                    if (answers.all { it != null }) {
                        if (pick || listed) showList() else tryStart()
                    } else if (!pick) {
                        tryStart()
                        if (!started && !waitingForEarlier && readyStreams(answers, true).any { it.isVideo && it.playableOn(tv) && wanted(it) }) {
                            waitingForEarlier = true
                            main.postDelayed({ tryStart(allowGaps = true) }, 800)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (together) RoomUi.unlisten(togetherSteps)
        stepCard?.dismiss()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("original", original)
        if (viewerPickedAudio) outState.putString("audio", audio)
    }

    private fun showLanguages(streams: List<Stream>, keepRows: Boolean, redraw: () -> Unit) {
        val hasEnglish = streams.any { it.audioLanguages.isEmpty() || it.multiAudio }
        val mine = Languages.base(preferredAudio)
        val implicitOriginal = original?.takeIf { streams.any { it.audioLanguages.isEmpty() } }
        val codes = (streams.flatMap { it.audioLanguages } + listOfNotNull("en".takeIf { hasEnglish }, implicitOriginal)).distinct()
            .sortedWith(compareBy({ it != mine }, { it != "en" }, ::languageName))
        audio = sourceAudio(original, codes, viewerPickedAudio || keepRows, audio)
        if (codes.size < 2) return
        val options = listOf(getString(R.string.streams_all_languages)) + codes.map(::languageName)
        val pill = audioPill
        val focusedFace = HomeStyle.pill(HomeStyle.WHITE)
        val idleFace = outlined(GLASS)
        val focusedTint = ColorStateList.valueOf(HomeStyle.BLACK)
        val idleTint = ColorStateList.valueOf(TEXT_2)
        fun label() {
            val name = options[codes.indexOf(audio) + 1]
            pill.value.text = if (showOriginalAudio(audio, original)) getString(R.string.streams_original, name) else name
        }
        fun update() {
            val on = pill.view.isFocused
            pill.key.setTextColor(if (on) HomeStyle.BLACK else TEXT_3)
            pill.value.setTextColor(if (on) HomeStyle.BLACK else if (audio != null) TUNGSTEN else TEXT_2)
            pill.chevron.imageTintList = if (on) focusedTint else idleTint
            pill.view.background = if (on) focusedFace else idleFace
            // It grows from its end edge, which is the header's: grown from its middle, its end was cut flat (tv-second).
            pill.view.pivotX = if (pill.view.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0f else pill.view.width.toFloat()
            pill.view.scaleX = if (on) 1.04f else 1f
            pill.view.scaleY = pill.view.scaleX
        }
        pill.key.typeface = semiBoldFace
        pill.view.visibility = View.VISIBLE
        pill.view.setOnFocusChangeListener { _, _ -> update() }
        pill.view.setOnClickListener {
            choose(getString(R.string.tab_audio), options, checked = codes.indexOf(audio) + 1, contentTint = sourcesTint) {
                audio = codes.getOrNull(it - 1)
                viewerPickedAudio = true
                label()
                update()
                redraw()
            }
        }
        label()
        update()
    }

    /**
     * A QR code for [addon]'s settings page, to set it up on a phone: a debrid service when it found [torrentsOnly], a new
     * key when it refused this one. It opens a fresh setup (see [Addon.configureUrl]); null if the address is too long
     * for a code.
     */
    private fun setupCode(addon: Addon, torrentsOnly: Boolean): View? {
        val page = addon.configureUrl ?: return null
        val code = runCatching { qrBitmap(page, dp(112)) }.getOrNull() ?: return null
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(12), 0)
            addView(ImageView(context).apply {
                setImageBitmap(code); background = rounded(TEXT, 8); setPadding(dp(4), dp(4), dp(4), dp(4))
            }, wrap())
            addView(column(Gravity.START,
                text(getString(R.string.streams_scan, addon.name), BODY, bold = true).onArt(),
                text(if (torrentsOnly) R.string.streams_scan_debrid else R.string.streams_scan_key,
                    SMALL, color = TEXT_2).onArt().marginTop(6),
            ), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        }
    }

    /**
     * The order to try sources in: when the player asked for a lower quality, the tallest that's left first; then the
     * file played last time for this video (debrid links expire, so the link is fresh but the release is the same), then
     * the release the previous episode used (AIOStreams' bingeGroup), then the addon's own order, with releases above the
     * screen's resolution or HDR on a screen without it moved down, 3D and hard-coded subtitles last, and then Settings'
     * stream preferences. The sort is stable, so ties keep the addon's order.
     */
    private fun rank(streams: List<Stream>, videoId: String): List<Stream> =
        StreamsResolver.rank(this, streams, videoId, intent.getStringExtra("id"), intent.getIntExtra("maxHeight", 0))

    private fun wanted(s: Stream): Boolean =
        StreamsResolver.wanted(this, s, intent.getIntExtra("maxHeight", 0))

    private fun messageText(message: String) = text(message, SMALL, color = TEXT_2).onArt().apply { setPadding(dp(12), 0, 0, dp(8)) }

    private fun launchPlayer(sources: String, picked: Boolean = false) {
        val play = Intent(this, PlayerActivity::class.java).putExtras(intent).putExtra("sources", sources)
        play.removeExtra("message") // this page's, not the player's: its Change Stream list would show it over a source that plays
        failedLine?.let { (it.parent as? ViewGroup)?.removeView(it) } // a new pick: the last one's failure is old news
        failedLine = null
        if (picked) {
            pickedFrom = java.lang.ref.WeakReference(this)
            startActivityForResult(play.putExtra("picked", true), PICKED_REQUEST)
        } else startActivity(play)
        // Clear initial resume flags so backing out and picking another source uses saved playback progress.
        intent.removeExtra("resumeAt")
        intent.removeExtra("startOver")
    }

    private fun streamRow(s: Stream, best: Boolean, now: Boolean): View {
        val row = column(Gravity.CENTER_VERTICAL)
        val quality = heightLabel(s.height) ?: getString(R.string.streams_auto)
        val release = if (asAddonWrites) null else s.releaseType.let {
            text(it, BODY, color = TEXT_2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        }
        val badge = if (asAddonWrites) null else if (now) tag(R.string.streams_playing) else if (best) tag(bestWords) else null
        // A P2P torrent can take half a minute to find peers (owner: keep the label for torrents; uncached debrid is hidden).
        val warning = if (s.torrent != null && !asAddonWrites) text(R.string.streams_slow_start, LABEL_SP, bold = true, color = TEXT_3) else null
        val size = text(sourceSize(s.size), BODY, bold = true, color = TEXT_2).apply {
            gravity = Gravity.END; minWidth = dp(46)
            if (asAddonWrites && SIZE_WORDS.containsMatchIn(s.description)) visibility = View.GONE // the add-on's text says it, unless cut there (A-037)
        }
        val sizeGap = dp(10)
        val releaseGap = if (release != null) dp(7) else 0
        val line = if (badge == null || warning == null) LinearLayout(this) else object : LinearLayout(this) {
            // At very large system text sizes Slow Start can wrap. Reserve the single-line badge and size first.
            val reserved: Int
            init {
                badge.measure(0, 0)
                size.measure(0, 0)
                reserved = qualityWidth + releaseGap + sizeGap + badge.measuredWidth + size.measuredWidth
            }
            override fun measureChildWithMargins(child: View, widthSpec: Int, widthUsed: Int, heightSpec: Int, heightUsed: Int) {
                super.measureChildWithMargins(child, widthSpec, if (child === warning) reserved else widthUsed, heightSpec, heightUsed)
            }
        }
        line.gravity = Gravity.CENTER_VERTICAL
        line.minimumHeight = dp(20)
        line.addView(text(quality, BODY, bold = true).apply { maxLines = 1 }, LinearLayout.LayoutParams(qualityWidth, -2))
        val detail = when {
            asAddonWrites -> addonRowText(s, best, now, size)
            badge == null -> release ?: View(this)
            else -> FrameLayout(this).apply {
                // Keep the badge beside a short release. Only the release shrinks when the pair is too wide.
                val pair = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    release?.let { addView(it, wrap().apply { weight = 1f; marginEnd = releaseGap }) }
                    addView(badge, wrap())
                }
                addView(pair, FrameLayout.LayoutParams(-2, -2))
            }
        }
        line.addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
        warning?.let { line.addView(it, wrap().apply { marginStart = dp(8) }) }
        line.addView(size, wrap().apply { marginStart = sizeGap })
        row.addView(line, LinearLayout.LayoutParams(-1, -2))

        val video = if (asAddonWrites) null else s.videoFormat?.let { card(it, TEXT) }
        val sound = if (asAddonWrites) null else s.soundFormat?.let { card(soundWords(it, getString(R.string.audio_stereo)), TEXT_2) }
        fun styleCards(focused: Boolean) {
            (video?.background as? GradientDrawable)?.setColor(if (focused) 0x42F3EEE6 else FormatCard.VIDEO_FILL)
            (sound?.background as? GradientDrawable)?.setStroke(dp(1), if (focused) 0x4DFFF0DC else GLASS_EDGE)
            sound?.setTextColor(if (focused) TEXT else TEXT_2)
        }
        if (!asAddonWrites) {
            val cards = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(16) }
            val spoken = streamSpokenTag(s, audio, original, preferredAudio, multiAudioLabel)
            val language = spoken?.let { card(it, TUNGSTEN).apply {
                (background as GradientDrawable).setStroke(dp(1), CHOSEN_EDGE)
            } }
            listOfNotNull(video, sound, language).forEach { cards.addView(it, wrap().apply { marginEnd = dp(FormatCard.GAP) }) }
            // A row with no tags is one line high, so the list has no half-empty rows (A-034).
            if (cards.childCount > 0) row.addView(cards, LinearLayout.LayoutParams(-1, -2).apply { marginStart = qualityWidth; topMargin = dp(2) })
            styleCards(false)
        }
        return row.apply {
            val vertical = if (asAddonWrites) dp(7) else 0
            setPadding(dp(12), vertical, dp(12), vertical)
            minimumHeight = dp(if (asAddonWrites || childCount > 1) ROW_H2 else ROW_H)
            if (android.os.Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = TUNGSTEN_GLOW
            rowFocus { focused ->
                alpha = if (!focused && s.height in 1..719) .48f else 1f
                elevation = if (focused) dp(5).toFloat() else 0f
                release?.setTextColor(if (focused) TEXT else TEXT_2)
                size.setTextColor(if (focused) TEXT else TEXT_2)
                styleCards(focused)
            }
            alpha = if (s.height in 1..719) .48f else 1f
            setOnClickListener {
                if (together) return@setOnClickListener pickedTogether(s)
                val chosen = JSONArray(listOf(s.toJson())).toString()
                // Opened from the player (Change stream): it's still there, paused, and plays this from the same second.
                if (intent.getBooleanExtra("fromPlayer", false)) {
                    setResult(RESULT_OK, Intent().putExtra("sources", chosen))
                    return@setOnClickListener finish()
                }
                launchPlayer(chosen, picked = true)
            }
        }
    }

    /**
     * Back from a picked source that failed, and the automatic ones after it: this page says so in a line above the list, which no
     * scroll hides, with focus left on the row that was picked. The list's own message line goes, so it is not said twice.
     */
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICKED_REQUEST && resultCode == RESULT_CREDITS) return finish()
        val message = data?.getStringExtra("message")?.takeIf { requestCode == PICKED_REQUEST && resultCode == RESULT_OK } ?: return
        messageLine?.let { rowsShown?.removeView(it) }
        messageLine = null
        failedLine?.let { it.text = message; return }
        val scroll = rowsShown?.parent as? View ?: return
        val panel = scroll.parent as? ViewGroup ?: return
        failedLine = messageText(message).also {
            panel.addView(it, panel.indexOfChild(scroll), LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(16); topMargin = dp(8) })
        }
    }

    /** The room's answer to Use Source: its card over the list, then the lobby once the room is made. */
    private fun showStep() {
        if (isFinishing || isDestroyed) return
        // The picker closed (a new movie, or back to Movie Finished): the page under goes on.
        if (forMovie) return RoomUi.picker?.let(::showPick) ?: finish()
        val step = RoomUi.step
        if (replacing && (RoomUi.actions as? RoomAdapter)?.picking != true) return finish()
        if (!replacing && step == null && RoomUi.state != null) {
            if (!answering) return // the room changed while the host still chooses (someone joined): the list stays
            startActivity(Intent(this, LobbyActivity::class.java)) // a new room opens straight on its lobby
            return finish() // Back from the lobby (after Leave Room) lands on the title page
        }
        if (stepFor == step) return
        stepCard?.dismiss(); stepCard = null; stepFor = step
        if (step != null) answering = true
        // The card's own button closed it: forget it, so the next step shows its card even when it is the same one.
        val close = { stepCard = null; stepFor = null; RoomUi.step(null) }
        // Back to choosing, or to a retry whose own steps wait for the room's answer again: the list stays.
        val cancel = { answering = false; close() }
        stepCard = when (step) {
            RoomStep.CHECKING, RoomStep.CREATING -> stepCard(step, first = {
                cancel()
                RoomUi.actions?.cancelCreate()
                if (replacing && (RoomUi.actions as? RoomAdapter)?.picking == true) finish()
            })
            RoomStep.BAD_FILE -> stepCard(step, first = { cancel() })
            RoomStep.UNAVAILABLE, RoomStep.BUSY -> stepCard(step, first = { cancel(); RoomUi.actions?.retryCreate() }, second = { cancel() })
            RoomStep.UPDATE -> stepCard(step, first = { close(); finish() })
            else -> null
        }
    }

    /** Choose Another Movie's file list: its card for the picker's step; Back to Movies (or Back past the list) closes it. */
    private fun showPick(p: RoomMoviePicker.State) {
        if (p.step < RoomMoviePicker.Step.SOURCES) return finish()
        if (p.step == pickFor) return
        pickFor = p.step
        stepCard?.dismiss()
        stepCard = moviePickCard(p) { lastPicked?.let { RoomUi.actions?.useFile(it) } }
    }

    /**
     * OK on a file. A new room asks Use This Source? first. Another movie for the room opens the file on this TV straight away
     * (Bring Everyone Back to the Lobby? asks after), except a torrent: it asks first, as it can share the network address.
     */
    private fun pickedTogether(s: Stream) {
        val use = { if (!forMovie) RoomUi.movie = roomMovie; lastPicked = s; RoomUi.actions?.useFile(s); Unit }
        if (forMovie && s.torrent == null) use() else confirmFile(s.torrent != null, use)
    }

    /** Settings › Source list › As the add-on writes it: the add-on's own lines, as Stremio shows them. */
    private fun addonRowText(s: Stream, best: Boolean, now: Boolean, size: View) = column(Gravity.START).apply {
        val name = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (now || best) name.addView(tag(if (now) R.string.streams_playing else bestWords), wrap().apply { marginEnd = dp(7) })
        name.addView(text(s.title.lines().map(String::trim).filter(String::isNotEmpty).joinToString(" "), SMALL, bold = true, color = TEXT_2)
            .onArt().apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        addView(name)
        // Every line the add-on wrote, run together: AIOStreams puts one fact per line, which fit three sources a screen.
        addView(text(s.description.ifBlank { s.filename.orEmpty() }.lines().map(String::trim).filter(String::isNotEmpty).joinToString(HomeStyle.SEP), SMALL, color = TEXT)
            .onArt().apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                // A line cut before its size words gets the size back on the right, so every row shows one (A-037); a pack's size
                // ("[652.62 GiB]") left in sight counts as the row's. Decided before the frame is drawn, never in the layout pass
                // (a view shown during layout isn't laid out again), and that frame waits for the new layout.
                if (size.visibility == View.GONE) {
                    val line = this
                    viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            val shown = line.layout ?: return true
                            line.viewTreeObserver.removeOnPreDrawListener(this)
                            val cut = shown.getEllipsisCount(0)
                            if (cut == 0) return true
                            val end = shown.getEllipsisStart(0)
                            if (SIZE_WORDS.findAll(line.text).any { it.range.last < end }) return true
                            size.visibility = View.VISIBLE
                            return false
                        }
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }) // two lines a row (A-037)
    }

    private fun card(words: String, color: Int) = text(words, FormatCard.SP, bold = true, color = color).apply {
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        background = rounded(Color.TRANSPARENT, FormatCard.RADIUS)
        setPadding(dp(FormatCard.PAD_X), dp(FormatCard.PAD_Y), dp(FormatCard.PAD_X), dp(FormatCard.PAD_Y))
    }

    private var bestWords = R.string.streams_best_match

    /** BEST MATCH (BEST FOR EVERYONE in a room, [bestWords]), or on the source the player has open (Change Stream) PLAYING in its place (owner A-032). */
    private fun tag(words: Int) = card(getString(words).uppercase(), BASE).apply {
        textSize = TAG_SP
        letterSpacing = TAG_TRACK
        typeface = heavyFace
        background = rounded(TUNGSTEN, 4)
        setPadding(dp(6), dp(2), dp(6), dp(2))
    }

    /** [noSourceReasons] in the viewer's language. */
    private val sourceWords by lazy { object : SourceWords {
        // O-3: "had a problem" (it may have answered with an error), counted: "2 add-ons had a problem."
        override fun failed(count: Int, names: String) =
            if (count == 1) getString(R.string.no_sources_failed, names) else plural(R.plurals.no_sources_failed_more, count, names)
        override fun torrentsOnly(names: String) = getString(R.string.no_sources_torrents, names)
        override fun linksOnly(names: String) = getString(R.string.no_sources_links, names)
        override fun unplayable(count: Int) = plural(R.plurals.no_sources_unplayable, count)
        override fun uncached(count: Int, name: String) = plural(R.plurals.no_sources_uncached, count, name)
        override fun none(): String {
            val type = intent.getStringExtra("type") ?: "movie"
            val episode = type == "series" || (type != "movie" && !isLiveType(type) &&
                !intent.getStringExtra("episode").isNullOrBlank())
            return getString(if (episode) R.string.no_sources_episode else R.string.no_sources_none)
        }
        override fun reason(e: Throwable) = when (failureReason(e)) {
            // A whole sentence in the app's one-line list: its last stop goes, as the other reasons have none.
            "Stremio not running" -> getString(R.string.failure_local_server).trimEnd('.', '।')
            "key or sign-in refused" -> getString(R.string.failure_refused)
            "too many requests" -> getString(R.string.failure_too_many)
            "having problems" -> getString(R.string.failure_server)
            "timed out" -> getString(R.string.failure_timeout)
            "address not found" -> getString(R.string.failure_no_address)
            "connection refused" -> getString(R.string.failure_connection)
            "secure connection failed" -> getString(R.string.failure_secure)
            "not a source list" -> getString(R.string.failure_not_sources)
            "error" -> getString(R.string.failure_error)
            else -> getString(failureOf(e).message)
        }
    } }

    companion object {
        internal const val RESULT_CREDITS = RESULT_FIRST_USER
        internal const val ANOTHER_MOVIE = "anotherMovie" // opened by Choose Another Movie (RoomFinish.kt)
        private const val TRY = 3
        private val ADDON_ICONS = listOf("👤", "💾", "⚙") // Torrentio's seeders, size and provider
        private val SIZE_WORDS = Regex("""\d[\d.,]*\s?(?:[GMT]i?B)\b""", RegexOption.IGNORE_CASE)
        /** This page, while a source picked on it plays ([launchPlayer]). */
        private var pickedFrom: java.lang.ref.WeakReference<StreamsActivity>? = null

        /**
         * Next Episode from a player whose source was picked here: this page lists the episode before, so it goes, and Back from the new
         * episode's player reaches the title page (or, with Always Show Sources, the new episode's own Sources page). The player still
         * covers it, so nothing flashes. After the app's process was restored, or this page recreated, the reference is gone and the page
         * stays, as before.
         */
        internal fun closeUnderPlayer() {
            pickedFrom?.get()?.takeUnless { it.isFinishing }?.finish()
            pickedFrom = null
        }
    }
}

/** Unlabelled sources can carry English or the title's original audio. */
internal fun streamSpeaks(s: Stream, language: String, original: String?): Boolean {
    val base = Languages.base(language)
    return base in s.audioLanguages || ((base == "en" || base == original) && s.audioLanguages.isEmpty()) ||
        (s.multiAudio && (s.audioLanguages.isEmpty() || base == "en"))
}

/** Only All Languages needs row labels. A single original-language track adds no extra information. */
internal fun streamSpokenTag(s: Stream, filter: String?, original: String?, preferred: String, multi: String): String? {
    if (filter != null) return null
    val named = s.audioLanguages
    if (named.size >= 3 || (s.multiAudio && named.size < 2)) return multi
    val codes = named.ifEmpty { setOf(original ?: "en") }
    if (codes.singleOrNull() == original) return null
    val mine = Languages.base(preferred)
    return codes.sortedWith(compareBy({ it != mine }, { it != "en" }, ::languageName)).joinToString(" + ", transform = ::languageName)
}

internal fun sourceAudio(original: String?, codes: List<String>, viewerPicked: Boolean, previous: String?) =
    (if (viewerPicked) previous else original)?.takeIf { it in codes }

internal fun showOriginalAudio(audio: String?, original: String?) = audio != null && audio != "en" && audio == original

internal fun sourcesBySize(streams: List<Stream>) = streams.sortedByDescending { it.size }

internal fun languageName(code: String) =
    Locale(code).getDisplayLanguage(Locale.getDefault()).ifBlank { code }.replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** The format cards under a source (video filled, sound edged; semi-bold), which the loading page draws too. */
internal object FormatCard {
    const val SP = 11f
    const val PAD_X = 6 // dp
    const val PAD_Y = 1
    const val RADIUS = 4
    const val GAP = 5
    const val VIDEO_FILL = 0x24F3EEE6
}

/** The resolution as the Sources page writes it; null when the names don't say. */
internal fun heightLabel(height: Int) = when (height) { 2160 -> "4K"; 0 -> null; else -> "${height}p" }

/** [Stream.soundFormat] in words: "DD+ 5.1" is "Dolby Digital+ 5.1", a bare "2.0" is [stereo]. */
internal fun soundWords(sound: String, stereo: String) =
    if (sound == "2.0") stereo else if (sound.startsWith("DD")) sound.replaceFirst("DD", "Dolby Digital") else sound

internal fun sourceSize(size: Long): String = when {
    size <= 0 -> "—"
    size >= 999_500_000 -> "${(size / 1e9).roundToLong()} GB"
    else -> "${(size / 1e6).roundToLong()} MB"
}

/**
 * What went wrong when nothing is playable, one plain line each: add-ons that failed (and how), add-ons that only found
 * torrents (they need a debrid service) or only links for a browser or YouTube, and sources in a format this TV can't
 * decode.
 */
internal fun noSourceReasons(names: List<String>, failures: Array<Throwable?>, torrents: IntArray, links: IntArray, unplayable: Int,
                             words: SourceWords, uncached: IntArray = IntArray(names.size)): List<String> {
    val linkOnly = names.indices.filter { failures[it] == null && torrents[it] == 0 && links[it] > 0 }.map { names[it] }
    // Sources the debrid service hasn't downloaded yet are hidden (owner); say they exist, or "no sources" would be false.
    val waiting = names.indices.filter { failures[it] == null && uncached[it] > 0 }.map { words.uncached(uncached[it], names[it]) }
    return (hiddenSourceReasons(names, failures, torrents, words) + waiting + listOfNotNull(
        linkOnly.takeIf { it.isNotEmpty() }?.let { words.linksOnly(it.joinToString(", ")) },
        unplayable.takeIf { it > 0 }?.let(words::unplayable),
    )).ifEmpty { listOf(words.none()) }
}

/**
 * The add-ons that gave nothing the viewer can fix, shown under a list that has other sources too: ones that failed,
 * and ones that only found torrents (no debrid service). Browser links and formats the TV can't decode stay out: a
 * trailer add-on or one 10-bit release would put a line under every list.
 */
internal fun hiddenSourceReasons(names: List<String>, failures: Array<Throwable?>, torrents: IntArray,
                                 words: SourceWords): List<String> {
    val failed = names.indices.filter { failures[it] != null }.map { "${names[it]}: ${words.reason(failures[it]!!)}" }
    val torrentOnly = names.indices.filter { failures[it] == null && torrents[it] > 0 }.map { names[it] }
    return listOfNotNull(
        failed.takeIf { it.isNotEmpty() }?.let { words.failed(it.size, it.joinToString(", ")) },
        torrentOnly.takeIf { it.isNotEmpty() }?.let { words.torrentsOnly(it.joinToString(", ")) },
    )
}

/** The lines of [noSourceReasons], in the viewer's language from StreamsActivity. */
internal interface SourceWords {
    fun failed(count: Int, names: String): String
    fun torrentsOnly(names: String): String
    fun linksOnly(names: String): String
    fun unplayable(count: Int): String
    fun uncached(count: Int, name: String): String
    fun none(): String
    fun reason(e: Throwable): String
}

/** The same source across two fetches of the list: its link, or a torrent's hash and file. */
internal fun Stream.playKey() = url.ifEmpty { torrent?.let { "${it.infoHash}/${it.fileIndex}" }.orEmpty() }

/** A source's file, by name and size: the same file behind a link an add-on signs anew on every fetch. */
internal fun Stream.fileKey() = filename?.takeIf { it.isNotBlank() }?.let { "$it/$size" }

/** An add-on refused the request: its key or account expired, or was never set up. */
internal fun refusedKey(e: Throwable) = e is HttpError && (e.code == 401 || e.code == 403)

internal fun failureReason(e: Throwable): String = when {
    e is LocalServerDown -> "Stremio not running"
    refusedKey(e) -> "key or sign-in refused"
    e is HttpError && e.code == 429 -> "too many requests"
    e is HttpError && e.code >= 500 -> "having problems"
    e is java.net.SocketTimeoutException -> "timed out"
    e is java.net.UnknownHostException -> "address not found"
    e is java.net.ConnectException -> "connection refused"
    e is javax.net.ssl.SSLException -> "secure connection failed"
    e is org.json.JSONException -> "not a source list"
    e is HttpError -> "HTTP ${e.code}"
    else -> "error"
}
