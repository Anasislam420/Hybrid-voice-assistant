package com.anas.ai.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallContactResolver
import com.anas.ai.databinding.ActivityContactPermissionsBinding
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ContactPermissionsActivity : AppCompatActivity() {

    private lateinit var b: ActivityContactPermissionsBinding
    private val manager by lazy { (application as AnasApp).callingAgentManager }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityContactPermissionsBinding.inflate(layoutInflater)
        setContentView(b.root)
        AnasTheme.applySystemBars(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@ContactPermissionsActivity)
            }
        })

        val apps = SupportedCallingApp.entries
        b.spAddContactApp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, apps.map { it.displayName })

        b.btnAddApproveContact.setOnClickListener {
            val name = b.etAddContactName.text?.toString()?.trim().orEmpty()
            if (!CallContactResolver.isValidContactCandidate(name)) return@setOnClickListener
            val app = apps[b.spAddContactApp.selectedItemPosition.coerceAtLeast(0)]
            val key = CallContactResolver.buildKey(app, name)
            manager?.permissionManager?.approvePermanently(key, name, app)
            b.etAddContactName.setText("")
            renderList()
        }

        b.btnAddBlockContact.setOnClickListener {
            val name = b.etAddContactName.text?.toString()?.trim().orEmpty()
            if (!CallContactResolver.isValidContactCandidate(name)) return@setOnClickListener
            val app = apps[b.spAddContactApp.selectedItemPosition.coerceAtLeast(0)]
            val key = CallContactResolver.buildKey(app, name)
            manager?.permissionManager?.blockContact(key, name, app)
            b.etAddContactName.setText("")
            renderList()
        }

        renderList()
    }

    override fun onResume() {
        super.onResume()
        renderList()
    }

    private fun renderList() {
        val listContainer = b.llContactList
        listContainer.removeAllViews()
        val permMgr = manager?.permissionManager ?: return
        val records = permMgr.listAllContacts()

        if (records.isEmpty()) {
            val empty = TextView(this).apply {
                text = "কোনো সংরক্ষিত কন্টাক্ট অনুমতি নেই। নতুন কলার এলে অনুমতি চাওয়া হবে।"
                setTextColor(getColor(R.color.muted))
                textSize = 13f
                setPadding(8, 16, 8, 16)
            }
            listContainer.addView(empty)
            return
        }

        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        for (rec in records) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_glass)
                setPadding(24, 20, 24, 20)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 16
                layoutParams = lp
            }

            val title = TextView(this).apply {
                text = "${rec.displayName} (${rec.app.displayName})"
                setTextColor(getColor(R.color.text))
                textSize = 14f
            }
            val meta = TextView(this).apply {
                text = "State: ${rec.state.name} • Type: ${rec.approvalType} • Last: ${sdf.format(Date(rec.lastInteractionMs))}"
                setTextColor(getColor(R.color.muted))
                textSize = 12f
            }

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            if (rec.state != ContactPermissionState.APPROVED) {
                actions.addView(Button(this).apply {
                    text = "Allow"
                    setOnClickListener {
                        permMgr.approvePermanently(rec.contactKey, rec.displayName, rec.app)
                        renderList()
                    }
                })
            }
            if (rec.state != ContactPermissionState.BLOCKED) {
                actions.addView(Button(this).apply {
                    text = "Block"
                    setOnClickListener {
                        permMgr.blockContact(rec.contactKey, rec.displayName, rec.app)
                        renderList()
                    }
                })
            }
            actions.addView(Button(this).apply {
                text = "Revoke"
                setTextColor(getColor(R.color.danger))
                setOnClickListener {
                    permMgr.revokeApproval(rec.contactKey)
                    renderList()
                }
            })

            card.addView(title)
            card.addView(meta)
            card.addView(actions)
            listContainer.addView(card)
        }
    }
}
