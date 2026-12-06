package com.jarvis.assistant.ui.connectors

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import com.jarvis.assistant.connectors.ServiceConnectorId
import com.jarvis.assistant.connectors.ServiceConnectorState
import com.jarvis.assistant.connectors.ServiceConnectorsManager
import com.jarvis.assistant.databinding.ActivityServiceConnectorsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connectors Hub showcasing the exact 10 official integrations with real
 * credential setup, OAuth/API verification, test connection, permissions overview,
 * and clean disconnect/revoke actions.
 */
class ServiceConnectorsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityServiceConnectorsBinding
    private lateinit var adapter: ConnectorsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityServiceConnectorsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackConnectorsHub.setOnClickListener { finish() }
        binding.rvServiceConnectors.layoutManager = LinearLayoutManager(this)
        adapter = ConnectorsAdapter()
        binding.rvServiceConnectors.adapter = adapter
        refreshStates()
    }

    private fun refreshStates() {
        val list = ServiceConnectorId.values().map { id -> ServiceConnectorsManager.getState(id) }
        val connectedCount = list.count { it.isConnected }
        binding.tvConnectorsSummary.text = "$connectedCount / 10 Connected • Created by Raihan Sir"
        adapter.submit(list)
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
            val status: TextView = v.findViewById(R.id.tvConnectorStatus)
            val accountInfo: TextView = v.findViewById(R.id.tvConnectorAccountInfo)
            val btnConnect: Button = v.findViewById(R.id.btnConnectorConnect)
            val btnTest: Button = v.findViewById(R.id.btnConnectorTest)
            val btnPerms: Button = v.findViewById(R.id.btnConnectorPerms)
            val btnDisconnect: Button = v.findViewById(R.id.btnConnectorDisconnect)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_service_connector, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val st = items[position]
            val id = st.id
            holder.badgeIcon.text = id.badgeShort
            holder.name.text = id.displayName
            holder.subtitle.text = id.subtitle

            if (st.isConnected) {
                holder.status.text = "CONNECTED"
                holder.status.setTextColor(Color.parseColor("#10B981"))
            } else {
                holder.status.text = "DISCONNECTED"
                holder.status.setTextColor(Color.parseColor("#94A3B8"))
            }

            val detail = when {
                st.isConnected && st.accountInfo.isNotBlank() -> st.accountInfo
                !st.isConnected && st.lastError.isNotBlank() -> "Error: ${st.lastError}"
                else -> ""
            }
            if (detail.isNotBlank()) {
                holder.accountInfo.text = detail
                holder.accountInfo.setTextColor(Color.parseColor(if (st.isConnected) "#A7F3D0" else "#FCA5A5"))
                holder.accountInfo.visibility = View.VISIBLE
            } else {
                holder.accountInfo.visibility = View.GONE
            }

            holder.btnConnect.setOnClickListener { showSetupDialog(id) }
            holder.btnTest.setOnClickListener { runConnectionTest(id) }
            holder.btnPerms.setOnClickListener { showPermissionsDialog(id) }
            holder.btnDisconnect.isEnabled = st.isConnected
            holder.btnDisconnect.alpha = if (st.isConnected) 1f else 0.45f
            holder.btnDisconnect.setOnClickListener {
                ServiceConnectorsManager.disconnectAndRevoke(id)
                refreshStates()
                Toast.makeText(this@ServiceConnectorsActivity, "${id.displayName} disconnected & revoked.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
