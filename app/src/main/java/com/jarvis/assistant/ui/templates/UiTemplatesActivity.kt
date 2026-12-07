package com.jarvis.assistant.ui.templates

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.character.CharacterEngineState
import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterRenderFormat
import com.jarvis.assistant.character.CharacterRepository
import com.jarvis.assistant.character.CharacterSourceType
import com.jarvis.assistant.character.CharacterTemplate
import com.jarvis.assistant.character.VisemeLipSyncEngine
import com.jarvis.assistant.databinding.ActivityUiTemplatesBinding
import com.jarvis.assistant.ui.avatar.LiveCharacterStageView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class UiTemplatesActivity : AppCompatActivity() {

    private enum class GalleryFilter { ALL, RIGGED, VIDEO, IMPORTED }

    private lateinit var binding: ActivityUiTemplatesBinding
    private lateinit var adapter: TemplatesAdapter
    private var activeFilter = GalleryFilter.ALL
    private var searchQuery = ""
    private var activePreviewStageJob: Job? = null

    private val importImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val input = EditText(this).apply {
            hint = "Enter character name (e.g. Gojo)"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Import Live Character")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val customName = input.text?.toString()?.trim().orEmpty()
                val imported = CharacterRepository.importCustomCharacterFromImageUri(this, uri, customName)
                if (imported != null) {
                    Toast.makeText(this, "Imported '${imported.effectiveName}' cleanly!", Toast.LENGTH_SHORT).show()
                    refreshGallery()
                } else {
                    Toast.makeText(this, "Unable to import image file.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUiTemplatesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackTemplates.setOnClickListener { finish() }
        binding.btnRefreshTemplates.setOnClickListener {
            CharacterRepository.refreshCatalog(this)
            refreshGallery()
            Toast.makeText(this, "Character assets rescanned.", Toast.LENGTH_SHORT).show()
        }
        binding.btnImportCharacter.setOnClickListener {
            importImageLauncher.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
        }

        binding.rvCharacterTemplates.layoutManager = LinearLayoutManager(this)
        adapter = TemplatesAdapter()
        binding.rvCharacterTemplates.adapter = adapter

        setupFiltersAndSearch()
        refreshGallery()
    }

    override fun onResume() {
        super.onResume()
        CharacterRepository.refreshCatalog(this)
        refreshGallery()
    }

    override fun onDestroy() {
        activePreviewStageJob?.cancel()
        super.onDestroy()
    }

    private fun setupFiltersAndSearch() {
        val chips = mapOf(
            GalleryFilter.ALL to binding.chipFilterAll,
            GalleryFilter.RIGGED to binding.chipFilterRigged,
            GalleryFilter.VIDEO to binding.chipFilterVideo,
            GalleryFilter.IMPORTED to binding.chipFilterImported
        )

        fun updateChipUi() {
            chips.forEach { (filter, view) ->
                val selected = filter == activeFilter
                view.setBackgroundResource(
                    if (selected) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle
                )
                view.setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#334155"))
            }
        }

        chips.forEach { (filter, view) ->
            view.setOnClickListener {
                activeFilter = filter
                updateChipUi()
                refreshGallery()
            }
        }

        binding.etSearchCharacters.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                refreshGallery()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        updateChipUi()
    }

    private fun refreshGallery() {
        val all = CharacterRepository.refreshCatalog(this)
        val activeId = CharacterRepository.activeTemplate.value?.id ?: "myra_default"
        val q = searchQuery.lowercase(Locale.ROOT)
        val filtered = all.filter { tpl ->
            val matchFilter = when (activeFilter) {
                GalleryFilter.ALL -> true
                GalleryFilter.RIGGED -> tpl.renderFormat == CharacterRenderFormat.MESH_RIGGED_2D
                GalleryFilter.VIDEO -> tpl.renderFormat == CharacterRenderFormat.ANIMATED_VIDEO
                GalleryFilter.IMPORTED -> tpl.sourceType == CharacterSourceType.LOCAL_IMPORT
            }
            val matchQuery = q.isEmpty() ||
                tpl.effectiveName.lowercase(Locale.ROOT).contains(q) ||
                tpl.subtitle.lowercase(Locale.ROOT).contains(q) ||
                tpl.folderName.lowercase(Locale.ROOT).contains(q)
            matchFilter && matchQuery
        }
        binding.tvCatalogCount.text = "${filtered.size} OF ${all.size} TEMPLATES • assets/characters/"
        adapter.submit(filtered, activeId)
    }

    private fun showFullPreviewDialog(template: CharacterTemplate) {
        activePreviewStageJob?.cancel()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 8)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val stage = LiveCharacterStageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.density * 320).toInt()
            )
            setTemplate(template)
        }
        container.addView(stage)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }

        fun makeActionPill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(Color.parseColor("#0F172A"))
            setBackgroundResource(R.drawable.bg_connector_chip_idle)
            setPadding(24, 12, 24, 12)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(6, 0, 6, 0) }
            layoutParams = lp
            setOnClickListener { onClick() }
        }

        btnRow.addView(makeActionPill("Idle") {
            activePreviewStageJob?.cancel()
            stage.setEngineState(CharacterEngineState.IDLE)
            stage.setExpression(CharacterExpression.NEUTRAL)
        })
        btnRow.addView(makeActionPill("Listen") {
            activePreviewStageJob?.cancel()
            stage.setEngineState(CharacterEngineState.LISTENING)
            stage.setExpression(CharacterExpression.LISTENING)
        })
        if (template.capabilities.supportsLipSync) {
            btnRow.addView(makeActionPill("Test Lip-Sync") {
                activePreviewStageJob?.cancel()
                val text = "Hello! Main MYRA AI hoon, aur ab hum real time lip sync test kar rahe hain!"
                val duration = 3200L
                val timeline = VisemeLipSyncEngine.buildTextVisemeTimeline(text, duration)
                stage.setEngineState(CharacterEngineState.SPEAKING)
                stage.setExpression(CharacterExpression.HAPPY)
                activePreviewStageJob = lifecycleScope.launch {
                    val started = System.currentTimeMillis()
                    while (isActive) {
                        val elapsed = System.currentTimeMillis() - started
                        if (elapsed >= duration) break
                        stage.setVisemeFrame(VisemeLipSyncEngine.sampleTimelineAt(timeline, elapsed))
                        delay(30L)
                    }
                    stage.setEngineState(CharacterEngineState.IDLE)
                    stage.setExpression(CharacterExpression.NEUTRAL)
                }
            })
        }
        container.addView(btnRow)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(template.effectiveName)
            .setView(container)
            .setPositiveButton("Select This Character") { _, _ ->
                CharacterRepository.selectCharacter(this, template.id)
                refreshGallery()
                Toast.makeText(this, "'${template.effectiveName}' applied to Home!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()

        dialog.setOnDismissListener {
            activePreviewStageJob?.cancel()
            stage.setPaused(true)
        }
    }

    private inner class TemplatesAdapter : RecyclerView.Adapter<TemplatesAdapter.VH>() {
        private var items: List<CharacterTemplate> = emptyList()
        private var selectedId: String = "myra_default"

        fun submit(newItems: List<CharacterTemplate>, activeId: String) {
            items = newItems
            selectedId = activeId
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val previewStage: LiveCharacterStageView = v.findViewById(R.id.stageCardPreview)
            val name: TextView = v.findViewById(R.id.tvCharName)
            val subtitle: TextView = v.findViewById(R.id.tvCharSubtitle)
            val activeBadge: TextView = v.findViewById(R.id.tvCharActiveBadge)
            val badgeLipSync: TextView = v.findViewById(R.id.tvBadgeLipSync)
            val badgeAnim: TextView = v.findViewById(R.id.tvBadgeAnim)
            val detail: TextView = v.findViewById(R.id.tvBadgeCapabilitiesDetail)
            val btnSelect: TextView = v.findViewById(R.id.btnCharSelect)
            val btnPreview: TextView = v.findViewById(R.id.btnCharPreview)
            val btnEdit: TextView = v.findViewById(R.id.btnCharEdit)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_character_template, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val tpl = items[position]
            val isSelected = tpl.id == selectedId

            holder.previewStage.setMaxDecodeDimension(560)
            holder.previewStage.setTemplate(tpl)
            holder.previewStage.setEngineState(CharacterEngineState.IDLE)
            holder.previewStage.setPaused(false)

            holder.name.text = tpl.effectiveName
            holder.subtitle.text = tpl.subtitle
            holder.activeBadge.visibility = if (isSelected) View.VISIBLE else View.GONE

            if (tpl.capabilities.supportsLipSync) {
                holder.badgeLipSync.text = "Lip-Sync ✓"
                holder.badgeLipSync.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
                holder.badgeLipSync.setTextColor(Color.parseColor("#059669"))
            } else {
                holder.badgeLipSync.text = "Motion Loop"
                holder.badgeLipSync.setBackgroundResource(R.drawable.bg_connector_chip_idle)
                holder.badgeLipSync.setTextColor(Color.parseColor("#475569"))
            }

            holder.badgeAnim.text = when (tpl.renderFormat) {
                CharacterRenderFormat.ANIMATED_VIDEO -> "Animated Video ✓"
                CharacterRenderFormat.FRAME_SEQUENCE -> "Sprite Sequence ✓"
                CharacterRenderFormat.MESH_RIGGED_2D -> "Rigged 2D ✓"
            }

            val exprCount = tpl.capabilities.supportedExpressions.size
            val srcLabel = if (tpl.sourceType == CharacterSourceType.LOCAL_IMPORT) "Imported" else "assets/characters/${tpl.folderName}"
            holder.detail.text = if (exprCount > 0) "$exprCount Expressions • $srcLabel" else "Voice Glow • $srcLabel"

            holder.btnSelect.text = if (isSelected) "Selected ✓" else "Select"
            holder.btnSelect.setBackgroundResource(
                if (isSelected) R.drawable.bg_jarvis_status_badge_green else R.drawable.bg_connector_chip_active
            )
            holder.btnSelect.setTextColor(Color.parseColor(if (isSelected) "#059669" else "#FFFFFF"))

            holder.btnSelect.setOnClickListener {
                CharacterRepository.selectCharacter(this@UiTemplatesActivity, tpl.id)
                refreshGallery()
                Toast.makeText(this@UiTemplatesActivity, "'${tpl.effectiveName}' selected for Home!", Toast.LENGTH_SHORT).show()
            }

            holder.btnPreview.setOnClickListener {
                showFullPreviewDialog(tpl)
            }

            holder.btnEdit.setOnClickListener {
                startActivity(
                    Intent(this@UiTemplatesActivity, CharacterEditorActivity::class.java)
                        .putExtra(CharacterEditorActivity.EXTRA_CHARACTER_ID, tpl.id)
                )
            }
        }

        override fun onViewRecycled(holder: VH) {
            holder.previewStage.setPaused(true)
            super.onViewRecycled(holder)
        }
    }
}
