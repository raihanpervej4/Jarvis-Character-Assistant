package com.jarvis.assistant.ui.design

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityUiDesignStudioBinding
import com.jarvis.assistant.ui.avatar.AvatarCharacterView.AvatarState
import com.jarvis.assistant.ui.effects.Ui3dEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI Design Studio with two independent tabs: VIDEO UI and CHARACTER UI.
 * Selections save independently and render live on the MYRA Assistant Home Screen.
 */
class UiDesignStudioActivity : AppCompatActivity() {

    private enum class StudioTab { VIDEO, CHARACTER }

    private lateinit var binding: ActivityUiDesignStudioBinding
    private val preferences by lazy { JarvisApp.instance.preferences }

    private var activeTab: StudioTab = StudioTab.VIDEO
    private var videoItems: List<VideoUiItem> = emptyList()
    private var characterItems: List<CharacterUiItem> = emptyList()

    private var draftVideoId: String = ""
    private var draftCharacterId: String = ""
    private var draftMuted: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUiDesignStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        videoItems = UiDesignRegistry.getVideos(this)
        characterItems = UiDesignRegistry.getCharacters(this)

        draftVideoId = preferences.selectedVideoUiId.ifBlank { videoItems.firstOrNull()?.id.orEmpty() }
        draftCharacterId = preferences.selectedCharacterUiId.ifBlank { characterItems.firstOrNull()?.id.orEmpty() }
        draftMuted = preferences.isVideoUiMuted

        activeTab = when (preferences.activeHomeVisualMode) {
            HomeVisualMode.CHARACTER -> StudioTab.CHARACTER
            else -> StudioTab.VIDEO
        }

        binding.rvStudioItems.layoutManager = GridLayoutManager(this, 2)
        setupListeners()
        renderTab(activeTab)
    }

    private fun setupListeners() {
        binding.btnStudioBack.setOnClickListener { finish() }
        Ui3dEffects.attach3dPressEffect(binding.btnApplySaveStudio, binding.btnResetDefaultUi, binding.btnStudioBack)

        binding.tabVideoUi.setOnClickListener {
            if (activeTab != StudioTab.VIDEO) {
                activeTab = StudioTab.VIDEO
                renderTab(activeTab)
            }
        }
        binding.tabCharacterUi.setOnClickListener {
            if (activeTab != StudioTab.CHARACTER) {
                activeTab = StudioTab.CHARACTER
                renderTab(activeTab)
            }
        }

        binding.btnStudioMuteToggle.setOnClickListener {
            draftMuted = !draftMuted
            binding.studioVideoPreview.setMuted(draftMuted)
            updateMuteLabel()
        }

        binding.btnAnimIdle.setOnClickListener {
            binding.studioCharacterPreview.setAudioData(0f, 0f)
            binding.studioCharacterPreview.setState(AvatarState.IDLE)
        }
        binding.btnAnimListen.setOnClickListener {
            binding.studioCharacterPreview.setAudioData(0.32f, 0.25f)
            binding.studioCharacterPreview.setState(AvatarState.LISTENING)
        }
        binding.btnAnimSpeak.setOnClickListener {
            binding.studioCharacterPreview.setState(AvatarState.SPEAKING)
            binding.studioCharacterPreview.setAudioData(0.75f, 0.65f)
        }
        binding.btnAnimThink.setOnClickListener {
            binding.studioCharacterPreview.setAudioData(0.18f, 0.1f)
            binding.studioCharacterPreview.setState(AvatarState.THINKING)
        }
        binding.btnAnimSpecial.setOnClickListener {
            binding.studioCharacterPreview.triggerSpecialAbility()
        }

        binding.btnApplySaveStudio.setOnClickListener {
            applyAndSaveCurrentTab()
        }

        binding.btnResetDefaultUi.setOnClickListener {
            preferences.activeHomeVisualMode = HomeVisualMode.DEFAULT
            Toast.makeText(this, "Restored Default Assistant Home UI.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun renderTab(tab: StudioTab) {
        if (tab == StudioTab.VIDEO) {
            binding.tabVideoUi.setBackgroundResource(R.drawable.bg_studio_tab_active)
            binding.tabVideoUi.setTextColor(Color.WHITE)
            binding.tabCharacterUi.background = null
            binding.tabCharacterUi.setTextColor(Color.parseColor("#94A3B8"))

            binding.tvStudioSectionLabel.text = "AVAILABLE VIDEO LIBRARY"
            binding.studioCharacterPreview.pauseAnimation()
            binding.studioCharacterPreview.visibility = View.GONE
            binding.scrollAnimTestPills.visibility = View.GONE

            binding.studioVideoPreview.visibility = View.VISIBLE
            binding.btnStudioMuteToggle.visibility = View.VISIBLE
            updateMuteLabel()

            val current = videoItems.firstOrNull { it.id == draftVideoId } ?: videoItems.firstOrNull()
            if (current != null) {
                draftVideoId = current.id
                binding.tvPreviewTitle.text = current.name
                binding.studioVideoPreview.playVideoAsset(current.videoAsset, draftMuted)
            }
            binding.btnApplySaveStudio.text = "APPLY & SAVE VIDEO UI"
            bindVideoAdapter()
        } else {
            binding.tabCharacterUi.setBackgroundResource(R.drawable.bg_studio_tab_active)
            binding.tabCharacterUi.setTextColor(Color.WHITE)
            binding.tabVideoUi.background = null
            binding.tabVideoUi.setTextColor(Color.parseColor("#94A3B8"))

            binding.tvStudioSectionLabel.text = "AVAILABLE CHARACTER LIBRARY"
            binding.studioVideoPreview.pausePlayback()
            binding.studioVideoPreview.visibility = View.GONE
            binding.btnStudioMuteToggle.visibility = View.GONE

            binding.studioCharacterPreview.visibility = View.VISIBLE
            binding.scrollAnimTestPills.visibility = View.VISIBLE
            binding.studioCharacterPreview.resumeAnimation()

            val current = characterItems.firstOrNull { it.id == draftCharacterId } ?: characterItems.firstOrNull()
            if (current != null) {
                draftCharacterId = current.id
                binding.tvPreviewTitle.text = current.name
                binding.studioCharacterPreview.loadCharacter(current)
            }
            binding.btnApplySaveStudio.text = "APPLY & SAVE CHARACTER UI"
            bindCharacterAdapter()
        }
    }

    private fun bindVideoAdapter() {
        val savedId = preferences.selectedVideoUiId
        val activeOnHome = preferences.activeHomeVisualMode == HomeVisualMode.VIDEO
        binding.rvStudioItems.adapter = StudioGridAdapter(
            items = videoItems.map { item ->
                GridEntry(
                    id = item.id,
                    title = item.name,
                    subtitle = item.subtitle,
                    isSelected = item.id == draftVideoId,
                    isSavedActive = activeOnHome && item.id == savedId
                )
            },
            loadThumb = { entry ->
                val video = videoItems.firstOrNull { it.id == entry.id }
                if (video != null) UiDesignRegistry.loadVideoThumbnail(this, video) else null
            },
            onSelect = { entry ->
                draftVideoId = entry.id
                val video = videoItems.firstOrNull { it.id == entry.id }
                if (video != null) {
                    binding.tvPreviewTitle.text = video.name
                    binding.studioVideoPreview.playVideoAsset(video.videoAsset, draftMuted)
                }
                bindVideoAdapter()
            }
        )
    }

    private fun bindCharacterAdapter() {
        val savedId = preferences.selectedCharacterUiId
        val activeOnHome = preferences.activeHomeVisualMode == HomeVisualMode.CHARACTER
        binding.rvStudioItems.adapter = StudioGridAdapter(
            items = characterItems.map { item ->
                GridEntry(
                    id = item.id,
                    title = item.name,
                    subtitle = item.subtitle,
                    isSelected = item.id == draftCharacterId,
                    isSavedActive = activeOnHome && item.id == savedId
                )
            },
            loadThumb = { entry ->
                val ch = characterItems.firstOrNull { it.id == entry.id }
                if (ch != null) UiDesignRegistry.loadCharacterBitmap(
                    this,
                    ch.thumbnailAsset.ifBlank { ch.imageAsset },
                    stripWhiteBackground = false,
                    maxDimension = 420
                ) else null
            },
            onSelect = { entry ->
                draftCharacterId = entry.id
                val ch = characterItems.firstOrNull { it.id == entry.id }
                if (ch != null) {
                    binding.tvPreviewTitle.text = ch.name
                    binding.studioCharacterPreview.loadCharacter(ch)
                    binding.studioCharacterPreview.triggerSpecialAbility()
                }
                bindCharacterAdapter()
            }
        )
    }

    private fun applyAndSaveCurrentTab() {
        if (activeTab == StudioTab.VIDEO) {
            if (draftVideoId.isBlank()) return
            preferences.selectedVideoUiId = draftVideoId
            preferences.isVideoUiMuted = draftMuted
            preferences.activeHomeVisualMode = HomeVisualMode.VIDEO
            val name = videoItems.firstOrNull { it.id == draftVideoId }?.name ?: "Video UI"
            Toast.makeText(this, "Applied $name to Home Screen!", Toast.LENGTH_SHORT).show()
            bindVideoAdapter()
        } else {
            if (draftCharacterId.isBlank()) return
            preferences.selectedCharacterUiId = draftCharacterId
            preferences.activeHomeVisualMode = HomeVisualMode.CHARACTER
            val name = characterItems.firstOrNull { it.id == draftCharacterId }?.name ?: "Character UI"
            Toast.makeText(this, "Applied $name to Home Screen!", Toast.LENGTH_SHORT).show()
            bindCharacterAdapter()
        }
        finish()
    }

    private fun updateMuteLabel() {
        binding.btnStudioMuteToggle.text = if (draftMuted) "Audio: Muted" else "Audio: Unmuted"
    }

    override fun onResume() {
        super.onResume()
        if (activeTab == StudioTab.VIDEO) {
            binding.studioVideoPreview.resumePlayback()
        } else {
            binding.studioCharacterPreview.resumeAnimation()
        }
    }

    override fun onPause() {
        binding.studioVideoPreview.pausePlayback()
        binding.studioCharacterPreview.pauseAnimation()
        super.onPause()
    }

    override fun onDestroy() {
        binding.studioVideoPreview.releasePlayer()
        super.onDestroy()
    }

    private data class GridEntry(
        val id: String,
        val title: String,
        val subtitle: String,
        val isSelected: Boolean,
        val isSavedActive: Boolean
    )

    private inner class StudioGridAdapter(
        private val items: List<GridEntry>,
        private val loadThumb: suspend (GridEntry) -> Bitmap?,
        private val onSelect: (GridEntry) -> Unit
    ) : RecyclerView.Adapter<StudioGridAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val card: LinearLayout = view.findViewById(R.id.cardStudioGridItem)
            val thumb: ImageView = view.findViewById(R.id.ivStudioThumb)
            val badge: TextView = view.findViewById(R.id.tvStudioBadge)
            val title: TextView = view.findViewById(R.id.tvStudioItemName)
            val subtitle: TextView = view.findViewById(R.id.tvStudioItemSubtitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_studio_asset_card, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.subtitle.text = item.subtitle
            holder.card.setBackgroundResource(
                if (item.isSelected) R.drawable.bg_studio_glass_card_selected else R.drawable.bg_studio_glass_card
            )
            if (item.isSavedActive) {
                holder.badge.text = "ACTIVE"
                holder.badge.visibility = View.VISIBLE
            } else if (item.isSelected) {
                holder.badge.text = "PREVIEW"
                holder.badge.visibility = View.VISIBLE
            } else {
                holder.badge.visibility = View.GONE
            }

            holder.thumb.setImageDrawable(null)
            holder.thumb.tag = item.id
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { loadThumb(item) }
                if (holder.thumb.tag == item.id && bmp != null) {
                    holder.thumb.setImageBitmap(bmp)
                }
            }
            holder.card.setOnClickListener { onSelect(item) }
        }
    }
}
