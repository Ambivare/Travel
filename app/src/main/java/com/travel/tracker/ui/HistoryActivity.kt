package com.travel.tracker.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.travel.tracker.data.TravelDatabase
import com.travel.tracker.data.TravelSession
import com.travel.tracker.databinding.ActivityHistoryBinding
import com.travel.tracker.databinding.ItemSessionBinding
import com.travel.tracker.utils.FormatUtils
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private lateinit var adapter: SessionAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.title = "Travel History"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        adapter = SessionAdapter(
            onItemClick = { session ->
                startActivity(
                    Intent(this, SessionDetailActivity::class.java)
                        .putExtra(SessionDetailActivity.EXTRA_SESSION_ID, session.id)
                )
            },
            onItemLongClick = { session -> confirmDelete(session) }
        )

        binding.recycler.apply {
            layoutManager = LinearLayoutManager(this@HistoryActivity)
            this.adapter = this@HistoryActivity.adapter
            addItemDecoration(DividerItemDecoration(context, DividerItemDecoration.VERTICAL))
        }

        binding.btnClearAll.setOnClickListener { confirmClearAll() }

        observeSessions()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun observeSessions() {
        val db = TravelDatabase.getInstance(this)
        lifecycleScope.launch {
            db.travelDao().getAllSessions().collectLatest { sessions ->
                adapter.submitList(sessions)
                binding.emptyState.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE
                binding.btnClearAll.isEnabled = sessions.isNotEmpty()
            }
        }
    }

    private fun confirmDelete(session: TravelSession) {
        AlertDialog.Builder(this)
            .setTitle("Delete session?")
            .setMessage("Started ${FormatUtils.formatDate(session.startTime)}")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    TravelDatabase.getInstance(this@HistoryActivity).travelDao()
                        .deleteSession(session.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle("Clear all history?")
            .setMessage("This will permanently delete all travel sessions.")
            .setPositiveButton("Delete All") { _, _ ->
                lifecycleScope.launch {
                    TravelDatabase.getInstance(this@HistoryActivity).travelDao()
                        .deleteAllSessions()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

// ── Adapter ──────────────────────────────────────────────────────────────────

class SessionAdapter(
    private val onItemClick: (TravelSession) -> Unit,
    private val onItemLongClick: (TravelSession) -> Unit
) : RecyclerView.Adapter<SessionAdapter.VH>() {

    private var list: List<TravelSession> = emptyList()

    fun submitList(newList: List<TravelSession>) {
        list = newList
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSessionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(list[position])
    override fun getItemCount() = list.size

    inner class VH(private val b: ItemSessionBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(s: TravelSession) {
            b.tvDate.text = FormatUtils.formatDate(s.startTime)
            b.tvDistance.text = FormatUtils.formatDistance(s.totalDistanceMeters)
            b.tvDuration.text = FormatUtils.formatDuration(s.durationSeconds)
            b.tvMaxSpeed.text = FormatUtils.formatSpeed(s.maxSpeedKmh)
            b.tvAvgSpeed.text = FormatUtils.formatSpeed(s.avgSpeedKmh)
            b.activeChip.visibility = if (s.isActive) View.VISIBLE else View.GONE

            b.root.setOnClickListener { onItemClick(s) }
            b.root.setOnLongClickListener { onItemLongClick(s); true }
        }
    }
}
