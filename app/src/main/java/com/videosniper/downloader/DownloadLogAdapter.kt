package com.videosniper.downloader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * DownloadLogAdapter
 *
 * RecyclerView adapter for the download history list on the dashboard.
 * Uses ListAdapter + DiffUtil for efficient, flicker-free updates.
 */
class DownloadLogAdapter : ListAdapter<DownloadLogEntry, DownloadLogAdapter.ViewHolder>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadLogEntry>() {
            override fun areItemsTheSame(old: DownloadLogEntry, new: DownloadLogEntry) =
                old.timestamp == new.timestamp && old.url == new.url

            override fun areContentsTheSame(old: DownloadLogEntry, new: DownloadLogEntry) =
                old == new
        }

        private val DATE_FMT = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_download_log, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val tvFileName: TextView = view.findViewById(R.id.tvFileName)
        private val tvTimestamp: TextView = view.findViewById(R.id.tvTimestamp)
        private val tvStatus: TextView = view.findViewById(R.id.tvStatus)
        private val ivStatus: ImageView = view.findViewById(R.id.ivStatus)

        fun bind(entry: DownloadLogEntry) {
            tvFileName.text = entry.fileName
            tvTimestamp.text = DATE_FMT.format(Date(entry.timestamp))

            if (entry.success) {
                tvStatus.text = "Success"
                tvStatus.setTextColor(itemView.context.getColor(R.color.status_active))
                ivStatus.setImageResource(R.drawable.ic_check_circle)
                ivStatus.setColorFilter(itemView.context.getColor(R.color.status_active))
            } else {
                tvStatus.text = entry.errorMessage?.take(40) ?: "Failed"
                tvStatus.setTextColor(itemView.context.getColor(R.color.error))
                ivStatus.setImageResource(R.drawable.ic_error_circle)
                ivStatus.setColorFilter(itemView.context.getColor(R.color.error))
            }
        }
    }
}
