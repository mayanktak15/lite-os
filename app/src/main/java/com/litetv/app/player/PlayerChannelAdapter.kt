package com.litetv.app.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.litetv.app.R
import com.litetv.app.cache.ImageCache
import com.litetv.app.iptv.Channel

/**
 * Bounded RecyclerView adapter for the in-player channel browser.
 * Only binds and loads logos for visible rows, keeping memory usage minimal on 1 GB RAM TVs.
 */
class PlayerChannelAdapter(
    private val onChannelSelected: (Channel) -> Unit
) : RecyclerView.Adapter<PlayerChannelAdapter.ViewHolder>() {

    private var channels: List<Channel> = emptyList()
    private var activeStreamUrl: String = ""

    fun submitList(newChannels: List<Channel>, currentStreamUrl: String) {
        channels = newChannels
        activeStreamUrl = currentStreamUrl
        notifyDataSetChanged()
    }

    fun indexOfActive(): Int {
        return channels.indexOfFirst { it.streamUrl == activeStreamUrl }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_player_channel, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val channel = channels[position]
        holder.nameText.text = channel.name
        holder.groupText.text = channel.group.ifEmpty { "Live TV" }
        holder.activeBadge.visibility =
            if (channel.streamUrl == activeStreamUrl) View.VISIBLE else View.GONE
        ImageCache.getInstance().loadImage(channel.logoUrl, holder.logoView)
        holder.itemView.setOnClickListener { onChannelSelected(channel) }
    }

    override fun getItemCount(): Int = channels.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val logoView: ImageView = view.findViewById(R.id.browserChannelLogo)
        val nameText: TextView = view.findViewById(R.id.browserChannelName)
        val groupText: TextView = view.findViewById(R.id.browserChannelGroup)
        val activeBadge: TextView = view.findViewById(R.id.browserChannelActive)
    }
}
