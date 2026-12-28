package com.anynetftp.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.anynetftp.app.R
import com.anynetftp.app.databinding.ItemNetworkAddressBinding
import com.anynetftp.app.model.NetworkAddressInfo
import com.anynetftp.app.model.NetworkType

class AddressAdapter(
    private val onCopy: (String) -> Unit,
    private val onShowQr: (title: String, url: String) -> Unit
) : RecyclerView.Adapter<AddressAdapter.ViewHolder>() {

    private var items: List<NetworkAddressInfo> = emptyList()

    fun submitList(newItems: List<NetworkAddressInfo>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemNetworkAddressBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemNetworkAddressBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(info: NetworkAddressInfo) {
            val ctx = binding.root.context
            val localizedLabel = ctx.getString(
                when (info.type) {
                    NetworkType.HOTSPOT -> R.string.net_hotspot
                    NetworkType.USB_TETHERING -> R.string.net_usb
                    NetworkType.WIFI -> R.string.net_wifi
                    NetworkType.ETHERNET -> R.string.net_ethernet
                    NetworkType.BLUETOOTH -> R.string.net_bluetooth
                    NetworkType.VPN -> R.string.net_vpn
                    NetworkType.OTHER -> R.string.net_other
                }
            )
            binding.tvNetLabel.text = localizedLabel
            binding.tvInterfaceName.text = info.interfaceName
            binding.ivNetIcon.setImageResource(
                when (info.type) {
                    NetworkType.HOTSPOT -> R.drawable.ic_hotspot
                    NetworkType.USB_TETHERING -> R.drawable.ic_usb
                    NetworkType.WIFI -> R.drawable.ic_wifi
                    NetworkType.ETHERNET -> R.drawable.ic_ethernet
                    else -> R.drawable.ic_network
                }
            )

            binding.tvFtpUrl.text = info.ftpUrl
            binding.btnCopyFtp.setOnClickListener { onCopy(info.ftpUrl) }
            binding.btnQrFtp.setOnClickListener {
                onShowQr("FTP • $localizedLabel", info.ftpUrl)
            }

            if (info.httpEnabled) {
                binding.httpRow.visibility = View.VISIBLE
                binding.tvHttpUrl.text = info.httpUrl
                binding.btnCopyHttp.setOnClickListener { onCopy(info.httpUrl) }
                binding.btnQrHttp.setOnClickListener {
                    onShowQr("HTTP • $localizedLabel", info.httpUrl)
                }
            } else {
                binding.httpRow.visibility = View.GONE
            }
        }
    }
}
