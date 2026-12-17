package com.example.tools

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

data class DnsVpnState(
  val running: Boolean = false,
  val upstreamDns: String = "1.1.1.1",
  val queriesForwarded: Long = 0L,
  val queriesBlocked: Long = 0L,
  val blockRulesCount: Int = 0,
  val lastError: String? = null,
)

/**
 * Lightweight Non-Root Local VpnService DNS Changer.
 * Routes only virtual DNS traffic (10.88.0.1:53) through TUN and forwards to selected upstream resolver,
 * with optional user-enabled Shadow Hub DOMAIN-SUFFIX / DOMAIN-KEYWORD sinkholing.
 */
class VuzDnsVpnService : VpnService() {

  companion object {
    const val ACTION_START = "com.example.action.START_DNS_VPN"
    const val ACTION_STOP = "com.example.action.STOP_DNS_VPN"
    const val EXTRA_UPSTREAM_DNS = "upstream_dns"
    private const val CHANNEL_ID = "vuz_dns_vpn_channel"
    private const val NOTIF_ID = 4102

    private val _state = MutableStateFlow(DnsVpnState())
    val state: StateFlow<DnsVpnState> = _state.asStateFlow()

    @Volatile private var blockedDomains: Set<String> = emptySet()
    @Volatile private var blockedKeywords: Set<String> = emptySet()

    fun setShadowBlockRules(domains: Set<String>, keywords: Set<String>) {
      blockedDomains = domains.map { it.trim().lowercase().trimStart('.') }.filter { it.isNotEmpty() }.toSet()
      blockedKeywords = keywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
      _state.value = _state.value.copy(blockRulesCount = blockedDomains.size + blockedKeywords.size)
    }

    fun extractDnsQname(dnsQuery: ByteArray): String? {
      if (dnsQuery.size < 13) return null
      var idx = 12
      val labels = mutableListOf<String>()
      while (idx < dnsQuery.size) {
        val len = dnsQuery[idx].toInt() and 0xFF
        if (len == 0) break
        if ((len and 0xC0) != 0 || idx + 1 + len > dnsQuery.size) return null
        labels += String(dnsQuery, idx + 1, len, Charsets.US_ASCII)
        idx += 1 + len
      }
      return if (labels.isEmpty()) null else labels.joinToString(".").lowercase()
    }

    fun shouldBlockDomain(
      qname: String?,
      domains: Set<String> = blockedDomains,
      keywords: Set<String> = blockedKeywords,
    ): Boolean {
      val host = qname?.trim()?.lowercase()?.trimEnd('.') ?: return false
      if (host.isBlank()) return false
      if (domains.any { d -> host == d || host.endsWith(".$d") }) return true
      if (keywords.any { kw -> host.contains(kw) }) return true
      return false
    }

    fun buildNxDomainResponse(dnsQuery: ByteArray): ByteArray? {
      if (dnsQuery.size < 12) return null
      val resp = dnsQuery.copyOf()
      resp[2] = ((dnsQuery[2].toInt() and 0x01) or 0x81).toByte() // QR=1, RD preserved
      resp[3] = 0x83.toByte() // RA=1, RCODE=3 (NXDOMAIN)
      resp[6] = 0; resp[7] = 0 // ANCOUNT=0
      resp[8] = 0; resp[9] = 0 // NSCOUNT=0
      resp[10] = 0; resp[11] = 0 // ARCOUNT=0
      return resp
    }

    fun stop(context: Context) {
      val intent = Intent(context, VuzDnsVpnService::class.java).setAction(ACTION_STOP)
      context.startService(intent)
    }
  }

  private var tunFd: ParcelFileDescriptor? = null
  private val active = AtomicBoolean(false)
  private var worker: Thread? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      shutdownVpn()
      stopSelf()
      return START_NOT_STICKY
    }
    val upstream = intent?.getStringExtra(EXTRA_UPSTREAM_DNS)?.takeIf { it.isNotBlank() } ?: "1.1.1.1"
    startVpnTunnel(upstream)
    return START_STICKY
  }

  private fun ensureNotification(upstream: String): Notification {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Vuz Local DNS VPN", NotificationManager.IMPORTANCE_LOW)
      )
    }
    val openIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_lock_lock)
      .setContentTitle("Vuz DNS Changer Active")
      .setContentText("Upstream DNS: $upstream")
      .setContentIntent(openIntent)
      .setOngoing(true)
      .build()
  }

  private fun startVpnTunnel(upstream: String) {
    shutdownVpn()
    startForeground(NOTIF_ID, ensureNotification(upstream))
    runCatching {
      val builder = Builder()
        .setSession("VuzTool Local DNS")
        .setMtu(1500)
        .addAddress("10.88.0.2", 32)
        .addRoute("10.88.0.1", 32)
        .addDnsServer("10.88.0.1")
      val pfd = builder.establish() ?: error("VPN permission not granted by system")
      tunFd = pfd
      active.set(true)
      _state.value = DnsVpnState(running = true, upstreamDns = upstream, queriesForwarded = 0L, lastError = null)

      worker = Thread({
        runPacketLoop(pfd, upstream)
      }, "vuz-dns-vpn-loop").apply { start() }
    }.onFailure { err ->
      _state.value = DnsVpnState(running = false, upstreamDns = upstream, lastError = err.message)
      stopSelf()
    }
  }

  private fun runPacketLoop(pfd: ParcelFileDescriptor, upstreamIp: String) {
    val input = FileInputStream(pfd.fileDescriptor)
    val output = FileOutputStream(pfd.fileDescriptor)
    val packet = ByteArray(32767)
    val upstreamAddr = runCatching { InetAddress.getByName(upstreamIp) }.getOrNull() ?: return

    while (active.get()) {
      val len = runCatching { input.read(packet) }.getOrDefault(-1)
      if (len < 0) break
      if (len < 28) continue

      val version = (packet[0].toInt() ushr 4) and 0x0F
      val ihl = (packet[0].toInt() and 0x0F) * 4
      val proto = packet[9].toInt() and 0xFF
      if (version != 4 || proto != 17 || len < ihl + 8) continue // IPv4 UDP only

      val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or (packet[ihl + 3].toInt() and 0xFF)
      if (dstPort != 53) continue

      val srcPort = ((packet[ihl].toInt() and 0xFF) shl 8) or (packet[ihl + 1].toInt() and 0xFF)
      val dnsPayloadLen = len - (ihl + 8)
      val dnsQuery = packet.copyOfRange(ihl + 8, ihl + 8 + dnsPayloadLen)

      val qname = if (blockedDomains.isNotEmpty() || blockedKeywords.isNotEmpty()) extractDnsQname(dnsQuery) else null
      val isBlocked = qname != null && shouldBlockDomain(qname, blockedDomains, blockedKeywords)
      val dnsResponse = if (isBlocked) {
        buildNxDomainResponse(dnsQuery)
      } else {
        forwardDnsQuery(upstreamAddr, dnsQuery)
      } ?: continue

      val respPacket = buildIpv4UdpResponse(
        srcIp = packet.copyOfRange(16, 20), // original dst (10.88.0.1)
        dstIp = packet.copyOfRange(12, 16), // original src (10.88.0.2)
        srcPort = 53,
        dstPort = srcPort,
        payload = dnsResponse,
      )
      runCatching { output.write(respPacket) }
      _state.value = if (isBlocked) {
        _state.value.copy(queriesBlocked = _state.value.queriesBlocked + 1L)
      } else {
        _state.value.copy(queriesForwarded = _state.value.queriesForwarded + 1L)
      }
    }
  }

  private fun forwardDnsQuery(upstream: InetAddress, query: ByteArray): ByteArray? {
    return runCatching {
      DatagramSocket().use { sock ->
        protect(sock)
        sock.soTimeout = 3000
        sock.send(DatagramPacket(query, query.size, upstream, 53))
        val buf = ByteArray(4096)
        val resp = DatagramPacket(buf, buf.size)
        sock.receive(resp)
        buf.copyOfRange(0, resp.length)
      }
    }.getOrNull()
  }

  private fun buildIpv4UdpResponse(
    srcIp: ByteArray,
    dstIp: ByteArray,
    srcPort: Int,
    dstPort: Int,
    payload: ByteArray,
  ): ByteArray {
    val udpLen = 8 + payload.size
    val totalLen = 20 + udpLen
    val out = ByteArray(totalLen)
    val bb = ByteBuffer.wrap(out)

    // IPv4 Header (20 bytes)
    bb.put(0x45.toByte())
    bb.put(0x00.toByte())
    bb.putShort(totalLen.toShort())
    bb.putShort(1)
    bb.putShort(0x4000.toShort())
    bb.put(64.toByte())
    bb.put(17.toByte())
    bb.putShort(0) // checksum placeholder
    bb.put(srcIp)
    bb.put(dstIp)

    // UDP Header (8 bytes)
    bb.putShort(srcPort.toShort())
    bb.putShort(dstPort.toShort())
    bb.putShort(udpLen.toShort())
    bb.putShort(0) // IPv4 UDP checksum optional (0)
    bb.put(payload)

    val ipChecksum = ipv4HeaderChecksum(out, 20)
    out[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
    out[11] = (ipChecksum and 0xFF).toByte()
    return out
  }

  private fun ipv4HeaderChecksum(buf: ByteArray, headerLen: Int): Int {
    var sum = 0
    var i = 0
    while (i < headerLen) {
      val word = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
      sum += word
      while ((sum ushr 16) != 0) {
        sum = (sum and 0xFFFF) + (sum ushr 16)
      }
      i += 2
    }
    return sum.inv() and 0xFFFF
  }

  private fun shutdownVpn() {
    active.set(false)
    runCatching { tunFd?.close() }
    tunFd = null
    runCatching { worker?.interrupt() }
    worker = null
    _state.value = _state.value.copy(running = false)
    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
  }

  override fun onDestroy() {
    shutdownVpn()
    super.onDestroy()
  }
}
