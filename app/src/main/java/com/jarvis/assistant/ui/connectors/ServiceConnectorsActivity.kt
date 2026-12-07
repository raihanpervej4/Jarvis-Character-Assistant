package com.jarvis.assistant.ui.connectors

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.connectors.ConnectorCategory
import com.jarvis.assistant.connectors.ServiceConnectorId
import com.jarvis.assistant.connectors.ServiceConnectorState
import com.jarvis.assistant.connectors.ServiceConnectorsManager
import com.jarvis.assistant.databinding.ActivityServiceConnectorsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connectors Hub showcasing the exact 10 official integrations in a light
 * frosted-glass UI with live search, category filters, real API verification,
 * permissions inspection, and clean credential revocation.
 */
class ServiceConnectorsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityServiceConnectorsBinding
    private lateinit var adapter: ConnectorsAdapter

    private var activeCategory: ConnectorCategory = ConnectorCategory.ALL
    private var searchQuery: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityServiceConnectorsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackConnectorsHub.setOnClickListener { finish() }
        binding.btnConnectorsBell.setOnClickListener {
            val connectedNames = ServiceConnectorId.values()
                .map { ServiceConnectorsManager.getState(it) }
                .filter { it.isConnected }
                .joinToString("\n") { "• ${it.id.displayName}: ${it.accountInfo.ifBlank { "Connected" }}" }
                .ifBlank { "Abhi koi service connected nahi hai. Niche kisi bhi connector pe tap karke connect karein." }
            MaterialAlertDialogBuilder(this)
                .setTitle("Connectors Status")
                .setMessage(connectedNames)
                .setPositiveButton("OK", null)
                .show()
        }

        binding.rvServiceConnectors.layoutManager = LinearLayoutManager(this)
        adapter = ConnectorsAdapter()
        binding.rvServiceConnectors.adapter = adapter

        setupSearchAndChips()
        refreshStates()
    }

    private fun setupSearchAndChips() {
        val chipMap = mapOf(
            ConnectorCategory.ALL to binding.chipAll,
            ConnectorCategory.MESSAGING to binding.chipMessaging,
            ConnectorCategory.SOCIAL to binding.chipSocial,
            ConnectorCategory.MEDIA to binding.chipMedia,
            ConnectorCategory.DEVELOPER to binding.chipDeveloper
        )

        fun updateChipStyles() {
            chipMap.forEach { (category, view) ->
                val selected = category == activeCategory
                view.setBackgroundResource(
                    if (selected) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle
                )
                view.setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#334155"))
            }
        }

        chipMap.forEach { (category, view) ->
            view.setOnClickListener {
                activeCategory = category
                updateChipStyles()
                refreshStates()
            }
        }

        binding.etSearchConnectors.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                refreshStates()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        updateChipStyles()
    }

    private fun refreshStates() {
        val allStates = ServiceConnectorId.values().map { id -> ServiceConnectorsManager.getState(id) }
        val connectedCount = allStates.count { it.isConnected }
        binding.tvConnectorsSummary.text = "CONNECTORS  •  $connectedCount/10 CONNECTED"

        val filtered = allStates.filter { st ->
            val matchesCategory = activeCategory == ConnectorCategory.ALL || st.id.category == activeCategory
            val q = searchQuery.lowercase()
            val matchesQuery = q.isEmpty() ||
                st.id.displayName.lowercase().contains(q) ||
                st.id.subtitle.lowercase().contains(q)
            matchesCategory && matchesQuery
        }
        adapter.submit(filtered)
    }

    private fun showConnectorActionSheet(state: ServiceConnectorState) {
        val id = state.id
        val statusText = when {
            state.isConnected -> "Connected: ${state.accountInfo.ifBlank { "Verified" }}"
            state.lastError.isNotBlank() -> "Not Connected • Last Error: ${state.lastError}"
            else -> "Not Connected"
        }

        val options = mutableListOf(
            if (state.isConnected) "Update Credentials" else "Connect Account",
            "Test Connection",
            "Permissions & Security Docs"
        )
        if (state.isConnected) {
            options.add("Disconnect & Revoke")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("${id.displayName}  (${statusText})")
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showSetupDialog(id)
                    1 -> runConnectionTest(id)
                    2 -> showPermissionsDialog(id)
                    3 -> {
                        ServiceConnectorsManager.disconnectAndRevoke(id)
                        refreshStates()
                        Toast.makeText(this, "${id.displayName} disconnected & revoked.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSetupDialog(id: ServiceConnectorId) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etPrimary = EditText(this).apply {
            hint = id.primaryFieldHint
            inputType = if (id == ServiceConnectorId.TERMUX) InputType.TYPE_CLASS_TEXT else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(ServiceConnectorsManager.getPrimaryCredential(id))
        }
        container.addView(TextView(this).apply {
            text = id.primaryFieldLabel
            textSize = 12f
        })
        container.addView(etPrimary)

        var etSecondary: EditText? = null
        if (id.secondaryFieldLabel != null) {
            etSecondary = EditText(this).apply {
                hint = id.secondaryFieldHint ?: ""
                setText(ServiceConnectorsManager.getSecondaryValue(id))
            }
            container.addView(TextView(this).apply {
                text = id.secondaryFieldLabel
                textSize = 12f
                setPadding(0, 16, 0, 0)
            })
            container.addView(etSecondary)
        }

        container.addView(TextView(this).apply {
            text = "\n${id.permissionsSummary}"
            textSize = 11.5f
        })

        MaterialAlertDialogBuilder(this)
            .setTitle("Connect ${id.displayName}")
            .setView(container)
            .setPositiveButton("Verify & Connect") { _, _ ->
                val p1 = etPrimary.text?.toString().orEmpty()
                val p2 = etSecondary?.text?.toString().orEmpty()
                ServiceConnectorsManager.saveCredentials(id, p1, p2)
                runConnectionTest(id)
            }
            .setNeutralButton("API Docs / OAuth") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(id.setupGuideUrl)))
                } catch (_: Exception) {}
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runConnectionTest(id: ServiceConnectorId) {
        Toast.makeText(this, "Verifying ${id.displayName}...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val updated = withContext(Dispatchers.IO) {
                ServiceConnectorsManager.testAndConnect(this@ServiceConnectorsActivity, id)
            }
            refreshStates()
            val msg = if (updated.isConnected) {
                "Connected: ${updated.accountInfo}"
            } else {
                "Failed: ${updated.lastError}"
            }
            Toast.makeText(this@ServiceConnectorsActivity, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun showPermissionsDialog(id: ServiceConnectorId) {
        MaterialAlertDialogBuilder(this)
            .setTitle("${id.displayName} Permissions & Security")
            .setMessage(
                "${id.permissionsSummary}\n\n" +
                    "Credentials are encrypted on-device using Android Keystore (AES-256-GCM) and are never logged or shared."
            )
            .setPositiveButton("Open Setup Docs") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(id.setupGuideUrl)))
                } catch (_: Exception) {}
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private inner class ConnectorsAdapter : RecyclerView.Adapter<ConnectorsAdapter.VH>() {
        private var items: List<ServiceConnectorState> = emptyList()

        fun submit(newItems: List<ServiceConnectorState>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val badgeIcon: TextView = v.findViewById(R.id.tvConnectorBadgeIcon)
            val name: TextView = v.findViewById(R.id.tvConnectorName)
            val subtitle: TextView = v.findViewById(R.id.tvConnectorSubtitle)
            val connectedDot: View = v.findViewById(R.id.viewConnectedDot)
            val divider: View = v.findViewById(R.id.viewRowDivider)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_service_connector, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val st = items[position]
            val id = st.id
            holder.badgeIcon.text = if (id == ServiceConnectorId.TERMUX) ">_" else id.displayName.take(1).uppercase()
            holder.name.text = id.displayName

            if (st.isConnected) {
                val info = st.accountInfo.ifBlank { "Connected" }
                holder.subtitle.text = "Connected • $info"
                holder.subtitle.setTextColor(Color.parseColor("#059669"))
                holder.connectedDot.visibility = View.VISIBLE
            } else if (st.lastError.isNotBlank()) {
                holder.subtitle.text = st.lastError
                holder.subtitle.setTextColor(Color.parseColor("#DC2626"))
                holder.connectedDot.visibility = View.GONE
            } else {
                holder.subtitle.text = id.subtitle
                holder.subtitle.setTextColor(Color.parseColor("#475569"))
                holder.connectedDot.visibility = View.GONE
            }

            holder.divider.visibility = if (position == items.lastIndex) View.GONE else View.VISIBLE
            holder.itemView.setOnClickListener { showConnectorActionSheet(st) }
        }
    }
}
