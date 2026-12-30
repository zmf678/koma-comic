package com.arkreader.comic.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.arkreader.comic.ArkReaderApp
import com.arkreader.comic.R
import com.arkreader.comic.data.Chapter
import com.arkreader.comic.data.Comic
import com.arkreader.comic.data.ComicFormat
import com.arkreader.comic.databinding.ActivityComicDetailBinding
import com.arkreader.comic.databinding.ItemChapterBinding
import com.arkreader.comic.engine.VeneraScriptParser
import com.google.android.material.chip.Chip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ComicDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityComicDetailBinding
    private val app get() = ArkReaderApp.instance

    private var comicId: Long = 0L
    private var remoteSourceKey: String = ""
    private var remoteComicId: String = ""
    private var remotePreviewTitle: String = ""
    private var remotePreviewCover: String = ""
    private var remotePreviewSub: String = ""
    private var onlineLoaded = false
    private var onlineLoading = false
    private var onlineError = ""
    private var officialUrl = ""
    private var comic: Comic? = null
    private var chapters: List<Chapter> = emptyList()
    private var reversedOrder = false

    private val chapterAdapter = ChapterAdapter { chapter ->
        openReader(chapter, chapter.lastReadPage)
    }

    private val glassTouch = GlassTouch()

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (::binding.isInitialized && binding.detailScene.enabledGlass)
            glassTouch.dispatch(ev, binding.toolbar, binding.detailActions)
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        glassTouch.clear()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityComicDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        comicId = intent.getLongExtra(EXTRA_COMIC_ID, 0L)
        remoteSourceKey = intent.getStringExtra(EXTRA_SOURCE_KEY).orEmpty()
        remoteComicId = intent.getStringExtra(EXTRA_REMOTE_ID).orEmpty()
        remotePreviewTitle = intent.getStringExtra(EXTRA_REMOTE_TITLE).orEmpty()
        remotePreviewCover = intent.getStringExtra(EXTRA_REMOTE_COVER).orEmpty()
        remotePreviewSub = intent.getStringExtra(EXTRA_REMOTE_SUB).orEmpty()

        // Wide windows keep the controls visible beside the chapter list.
        val config = resources.configuration
        if (config.screenWidthDp >= 640 && config.screenWidthDp > config.screenHeightDp) {
            binding.detailColumns.orientation = android.widget.LinearLayout.HORIZONTAL
            binding.detailSummary.layoutParams = android.widget.LinearLayout.LayoutParams(0, -1, .54f).apply {
                setMargins(px(12), 0, 0, px(12))
            }
            binding.detailChapterCard.layoutParams = android.widget.LinearLayout.LayoutParams(0, -1, .46f).apply {
                setMargins(px(12), 0, px(12), px(12))
            }
        }
        binding.ivCover.showCoverLoading(true)
        binding.toolbar.setNavigationIconTint(getColor(R.color.text_primary))
        binding.toolbar.navigationContentDescription = "返回书架"
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.rvChapters.layoutManager = LinearLayoutManager(this)
        binding.rvChapters.adapter = chapterAdapter
        (binding.rvChapters.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvChapters.attachLiquidGlassScrollbar()

        applyLibraryMaterial(binding.root, binding.detailBackdrop, binding.detailContentRoot)
        binding.detailHeroCard.applyGlassPanelSurface(18f)
        binding.detailChapterCard.applyGlassPanelSurface(18f)
        if (GlassMotion.enabled) {
            binding.detailActions.applyLiquidGlass(binding.detailScene,
                LiquidGlassPreset.FROSTED_BAR, 28f, elevationDp = 5f)
            binding.toolbar.apply {
                layoutParams = (layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                    setMargins(px(12), px(8), px(12), px(12))
                }
                setTitleTextColor(getColor(R.color.text_primary))
                applyLiquidGlass(binding.detailScene, LiquidGlassPreset.FROSTED_BAR, 28f, elevationDp = 4f)
            }
            // Follow the same light field as home without consuming chapter or toolbar input.
            binding.toolbar.navigationIcon = binding.toolbar.navigationIcon?.mutate()?.apply {
                setTint(getColor(R.color.text_primary))
            }
            val primaryInk = getColor(R.color.text_primary)
            binding.btnReaderConfig.setTextColor(primaryInk)
            binding.btnBookshelf.setTextColor(primaryInk)
            listOf(binding.btnRead, binding.btnFavorite, binding.btnBookshelf,
                binding.btnReaderConfig, binding.btnOfficialWork, binding.btnReverseOrder).forEach { GlassMotion.press(it) }
            if (savedInstanceState == null) {
                GlassMotion.reveal(binding.detailSummary, scale = .965f, rise = 15)
                GlassMotion.reveal(binding.detailChapterCard, delay = 48, rise = 18)
                GlassMotion.reveal(binding.coverCard, delay = 24, scale = .89f, rise = 4)
            }
        } else {
            binding.detailActions.applyGlassPanelSurface(18f)
        }

        binding.btnRead.setOnClickListener {
            val c = comic ?: return@setOnClickListener
            if (chapters.isEmpty() && c.format == ComicFormat.ONLINE && !onlineLoading && !onlineLoaded) {
                VeneraScriptParser.parseVeneraComicUri(c.sourceUri)?.let { (key, id) -> fetchAndSyncRemoteDetails(key, id) }
                return@setOnClickListener
            }
            val target = if (c.lastReadChapterId > 0L) chapters.find { it.id == c.lastReadChapterId } else chapters.firstOrNull()
            if (target == null) {
                Toast.makeText(this, "原章节暂不可用，请重新扫描或选择其他章节", Toast.LENGTH_SHORT).show()
            } else {
                val startPage = if (target.id == c.lastReadChapterId) c.lastReadPage else target.lastReadPage
                openReader(target, startPage)
            }
        }

        binding.btnFavorite.setOnClickListener {
            val c = comic
            if (c == null) {
                Toast.makeText(this, "详情仍在加载中…", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val next = !c.isFavorite
            app.db.setFavorite(c.id, next)
            comic = c.copy(isFavorite = next)
            styleFavoriteButton(next)
            GlassMotion.pulse(binding.btnFavorite)
            Toast.makeText(this, if (next) "已加入收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
        }

        binding.btnOfficialWork.setOnClickListener { openComicWebsite(officialUrl) }
        binding.btnBookshelf.setOnClickListener { showBookshelfDialog() }
        binding.btnReaderConfig.setOnClickListener { showReaderConfigDialog() }
        binding.btnReverseOrder.setOnClickListener {
            reversedOrder = !reversedOrder
            renderChapters()
            binding.btnReverseOrder.contentDescription = if (reversedOrder) "切为正序" else "切为倒序"
            if (GlassMotion.enabled) {
                val angle = if (reversedOrder) 180f else 0f
                binding.btnReverseOrder.animate().cancel()
                if (GlassMotion.moving) binding.btnReverseOrder.animate().rotation(angle)
                    .setDuration(255).setInterpolator(GlassMotion.spring).start()
                else binding.btnReverseOrder.rotation = angle
                GlassMotion.reveal(binding.rvChapters, scale = .994f, rise = if (reversedOrder) 8 else -8)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loadDetail()
    }

    private fun applyCoverAtmosphere(bitmap: Bitmap?) {
        if (!app.prefs.glassMaterial || app.prefs.wallpaperEnabled || bitmap == null || bitmap.isRecycled) {
            binding.detailCoverAtmosphere.visibility = View.GONE
            return
        }
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        binding.detailCoverAtmosphere.visibility = View.VISIBLE
        binding.detailCoverAtmosphere.alpha = if (dark) 0.34f else 0.28f
        if (Build.VERSION.SDK_INT >= 31) {
            binding.detailCoverAtmosphere.setImageBitmap(bitmap)
            binding.toolbar.refreshLiquidGlassBackdrop()
            binding.detailActions.refreshLiquidGlassBackdrop()
            binding.detailCoverAtmosphere.setRenderEffect(
                RenderEffect.createBlurEffect(48f, 48f, Shader.TileMode.CLAMP)
            )
        } else {
            lifecycleScope.launch(Dispatchers.Default) {
                val small = runCatching {
                    val s = Bitmap.createScaledBitmap(bitmap, 72, 104, true)
                    LiquidGlassBinder.blurBitmapInPlace(s, 6)
                    s
                }.getOrNull() ?: return@launch
                withContext(Dispatchers.Main) {
                    if (!isDestroyed) {
                        binding.detailCoverAtmosphere.setImageBitmap(small)
                        binding.toolbar.refreshLiquidGlassBackdrop()
                        binding.detailActions.refreshLiquidGlassBackdrop()
                    }
                }
            }
        }
    }

    private fun loadDetail() {
        if (comicId <= 0L && remoteSourceKey.isNotEmpty() && remoteComicId.isNotEmpty()) {
            val coverKey = if (remotePreviewCover.isBlank()) "" else app.coverCache.makeKey("url:$remotePreviewCover")
            comicId = app.db.saveOnlinePreview(remoteSourceKey, remoteComicId, remotePreviewTitle, coverKey).id
            app.db.saveOnlineMetadata(comicId, intent.getStringExtra(EXTRA_REMOTE_DESCRIPTION).orEmpty(),
                tags = intent.getStringArrayListExtra(EXTRA_REMOTE_TAGS).orEmpty(), onlyMissing = true)
        }

        val loaded = app.db.getComic(comicId)
        if (loaded != null) {
            comic = loaded
            chapters = app.db.getChapters(comicId)
            bindLocalComicUi(loaded)
            if (loaded.format == ComicFormat.ONLINE && !onlineLoaded && !onlineLoading && onlineError.isEmpty()) {
                VeneraScriptParser.parseVeneraComicUri(loaded.sourceUri)?.let { (key, id) -> fetchAndSyncRemoteDetails(key, id) }
            }
            return
        }

        Toast.makeText(this, "未找到漫画信息", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun renderTagPills(tags: List<String>) {
        val group = binding.chipGroupTags
        group.removeAllViews()
        if (tags.isEmpty()) {
            group.visibility = View.GONE
            return
        }
        group.visibility = View.VISIBLE
        val density = resources.displayMetrics.density
        val shown = tags.take(12)
        shown.forEach { tag ->
            val chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                text = tag
                textSize = 11.5f
                isCheckable = false
                isClickable = false
                chipMinHeight = 28f * density
                chipCornerRadius = 8f * density
                setEnsureMinTouchTargetSize(false)
                applyGlassChip()
            }
            group.addView(chip)
        }
        if (tags.size > 12) {
            val moreChip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                text = "全部标签 (${tags.size})"
                textSize = 11.5f
                isCheckable = false
                chipMinHeight = 28f * density
                chipCornerRadius = 8f * density
                setEnsureMinTouchTargetSize(false)
                applyGlassChip()
                setOnClickListener {
                    KomaDialogBuilder(this@ComicDetailActivity)
                        .setTitle("作品标签 (${tags.size})")
                        .setMessage(tags.joinToString(" · "))
                        .setPositiveButton("关闭", null)
                        .show()
                }
            }
            group.addView(moreChip)
        }
    }

    private fun bindLocalComicUi(loaded: Comic) {
        binding.toolbar.title = if (GlassMotion.enabled) "作品详情" else loaded.title
        binding.tvTitle.text = if (loaded.unavailable) "暂不可用 · ${loaded.title}" else loaded.title
        val sourceLabel = if (loaded.format == ComicFormat.ONLINE) {
            val srcKey = VeneraScriptParser.parseVeneraComicUri(loaded.sourceUri)?.first.orEmpty()
            val srcName = app.db.getComicSource(srcKey)?.name ?: srcKey
            "在线源: $srcName"
        } else {
            val wh = app.db.getWarehouse(loaded.warehouseId)
            "仓库: ${wh?.name ?: "未知"}"
        }
        binding.tvMeta.text = "格式: ${loaded.format.name} · 章节: ${chapters.size} · $sourceLabel"

        val lastChap = chapters.find { it.id == loaded.lastReadChapterId }
        binding.tvLastRead.text = if (lastChap != null) {
            "上次阅读: ${lastChap.title} (第 ${loaded.lastReadPage + 1} 页)"
        } else {
            "尚未开始阅读"
        }
        binding.detailProgress.apply {
            visibility = if (lastChap != null && lastChap.pageCount > 0) View.VISIBLE else View.GONE
            if (lastChap != null && lastChap.pageCount > 0) {
                val portion = ((loaded.lastReadPage + 1L) * 1000L / lastChap.pageCount).toInt().coerceIn(0, 1000)
                contentDescription = "当前章节阅读进度"
                setProgress(portion, GlassMotion.moving)
            }
        }
        binding.btnRead.text = if (lastChap != null) "继续阅读" else "开始阅读"
        binding.btnRead.isEnabled = true
        styleFavoriteButton(loaded.isFavorite)
        binding.btnBookshelf.visibility = if (loaded.format == ComicFormat.ONLINE) View.GONE else View.VISIBLE
        val shelfCount = app.db.getBookshelfIdsForComic(loaded.id).size
        binding.btnBookshelf.text = if (shelfCount > 0) "书架 ($shelfCount)" else "加入本地书架"
        if (loaded.format == ComicFormat.ONLINE) {
            val (description, url, tags) = app.db.getOnlineMetadata(loaded.id)
            renderTagPills(tags)
            binding.tvDescription.visibility = if (description.isBlank()) View.GONE else View.VISIBLE
            binding.tvDescription.text = description
            binding.tvDescription.setOnClickListener {
                KomaDialogBuilder(this, binding.tvDescription).setTitle("简介").setMessage(description)
                    .setPositiveButton("关闭", null).show()
            }
            officialUrl = url
            binding.btnOfficialWork.visibility = if (url.isBlank()) View.GONE else View.VISIBLE
        }
        if (loaded.format == ComicFormat.ONLINE && chapters.isEmpty()) {
            binding.btnRead.isEnabled = !onlineLoading
            binding.btnRead.text = when {
                onlineLoading -> "加载中"
                onlineError.isNotEmpty() -> "重试"
                else -> "开始阅读"
            }
            if (onlineLoading) binding.tvLastRead.text = "正在加载详情与章节…"
            if (onlineError.isNotEmpty()) binding.tvLastRead.text = "加载失败：$onlineError"
        }

        val cfg = app.db.getReaderConfig(loaded.readerConfigId)
        binding.btnReaderConfig.text = "阅读配置: ${cfg.name}"

        if (loaded.coverCacheKey.isNotBlank()) {
            app.coverCache.getMemoryCover(loaded.coverCacheKey)?.let { cached ->
                binding.ivCover.setImageBitmap(cached)
                applyCoverAtmosphere(cached)
            } ?: lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { app.coverCache.libraryCover(this@ComicDetailActivity, app.db, loaded, allowLarge = true) }
                if (bmp != null) {
                    binding.ivCover.finishCover(bmp)
                    applyCoverAtmosphere(bmp)
                } else {
                    if (!onlineLoading) binding.ivCover.showCoverLoading(false)
                }
            }
        } else binding.ivCover.showCoverLoading(false)
        renderChapters()
    }

    private fun fetchAndSyncRemoteDetails(sourceKey: String, remoteId: String) {
        onlineLoading = true
        onlineError = ""
        comic?.let(::bindLocalComicUi)
        lifecycleScope.launch {
            val details = try {
                val loaded = app.veneraRuntime.loadComicDetails(sourceKey, remoteId)
                val coverUrl = loaded.cover.ifEmpty { remotePreviewCover }
                val coverKey = if (coverUrl.isBlank()) "" else app.coverCache.makeKey("url:$coverUrl")
                withContext(Dispatchers.IO) {
                    val id = app.db.upsertOnlineComic(sourceKey, remoteId, loaded.title, coverKey, loaded.chapters)
                    app.db.saveOnlineMetadata(id, loaded.description, loaded.url, loaded.tags.values.flatten().distinct().take(64))
                }
                if (coverUrl.isNotBlank()) launch {
                    val (_, bitmap) = withContext(Dispatchers.IO) { app.coverCache.getOrDownloadHttpCover(coverUrl, loaded.headers) }
                    binding.ivCover.finishCover(bitmap)
                    applyCoverAtmosphere(bitmap)
                }
                loaded
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                onlineError = error.message.orEmpty().lineSequence().first().ifBlank { "无法获取详情" }
                null
            }
            onlineLoading = false
            onlineLoaded = details != null
            loadDetail()
        }
    }

    private fun styleFavoriteButton(favorited: Boolean) {
        val btn = binding.btnFavorite
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        btn.isSelected = favorited
        if (favorited) {
            btn.text = "★ 已收藏"
            btn.backgroundTintList = ColorStateList.valueOf(if (dark) 0x48FFBE3D else 0x2EF59E0B)
            btn.strokeColor = ColorStateList.valueOf(if (dark) 0xFFFFC44D.toInt() else 0xFFEA910C.toInt())
            btn.setTextColor(if (dark) 0xFFFFD266.toInt() else 0xFF864800.toInt())
        } else {
            btn.text = "☆ 收藏"
            btn.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            btn.strokeColor = ColorStateList.valueOf(getColor(R.color.surface_border))
            btn.setTextColor(getColor(R.color.text_primary))
        }
    }

    private fun renderChapters() {
        val shown = if (reversedOrder) chapters.reversed() else chapters
        binding.tvChapterHeader.text = "章节列表 (${shown.size})"
        chapterAdapter.submitList(shown)
    }

    private fun showBookshelfDialog() {
        if (comicId > 0L) showComicBookshelves(comicId, ::loadDetail)
    }

    private fun showReaderConfigDialog() {
        if (comicId <= 0L) return
        val configs = app.db.getReaderConfigs()
        val c = comic ?: return
        val names = configs.map { it.name }.toTypedArray()
        val cur = configs.indexOfFirst { it.id == c.readerConfigId }.coerceAtLeast(0)
        KomaDialogBuilder(this, binding.btnReaderConfig)
            .setTitle("选择该漫画的阅读配置")
            .setSingleChoiceItems(names, cur) { dialog, which ->
                app.db.setComicReaderConfig(comicId, configs[which].id)
                dialog.dismiss()
                loadDetail()
            }
            .setPositiveButton("编辑配置") { _, _ ->
                startActivity(Intent(this, ReaderConfigActivity::class.java))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openReader(chapter: Chapter, pageIndex: Int) {
        startActivity(Intent(this, ComicReaderActivity::class.java).apply {
            putExtra(ComicReaderActivity.EXTRA_COMIC_ID, comicId)
            putExtra(ComicReaderActivity.EXTRA_CHAPTER_ID, chapter.id)
            putExtra(ComicReaderActivity.EXTRA_PAGE_INDEX, pageIndex)
        })
    }

    companion object {
        const val EXTRA_COMIC_ID = "extra_comic_id"
        const val EXTRA_SOURCE_KEY = "extra_source_key"
        const val EXTRA_REMOTE_ID = "extra_remote_id"
        const val EXTRA_REMOTE_TITLE = "extra_remote_title"
        const val EXTRA_REMOTE_COVER = "extra_remote_cover"
        const val EXTRA_REMOTE_DESCRIPTION = "extra_remote_description"
        const val EXTRA_REMOTE_TAGS = "extra_remote_tags"
        const val EXTRA_REMOTE_SUB = "extra_remote_sub"
    }
}

private class ChapterAdapter(
    private val onClick: (Chapter) -> Unit
) : RecyclerView.Adapter<ChapterAdapter.VH>() {

    private val items = mutableListOf<Chapter>()

    fun submitList(newItems: List<Chapter>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemChapterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        GlassMotion.press(b.root, .982f)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        holder.binding.root.applyGlassCardStyle(12f)
        holder.binding.tvChapterTitle.text = ch.title
        holder.binding.tvChapterProgress.text = when {
            ch.pageCount > 0 && ch.lastReadPage > 0 -> "${ch.lastReadPage + 1}/${ch.pageCount}"
            ch.pageCount > 0 -> "${ch.pageCount}页"
            else -> ""
        }
        holder.binding.root.setOnClickListener { onClick(ch) }
    }

    class VH(val binding: ItemChapterBinding) : RecyclerView.ViewHolder(binding.root)
}
