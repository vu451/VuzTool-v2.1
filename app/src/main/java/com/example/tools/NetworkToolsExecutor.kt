package com.example.tools

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.model.ToolExecutionResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

class NetworkToolsExecutor(
  private val context: Context,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .followRedirects(false)
      .build(),
) {
  fun execute(toolId: String, params: Map<String, String>): ToolExecutionResult {
    val start = System.currentTimeMillis()
    val res = runCatching {
      when (toolId) {
        "net_public_ip" -> publicIp()
        "net_local_interfaces" -> localInterfaces()
        "net_dns_lookup" -> dnsLookup(params["host"].orEmpty())
        "net_reverse_dns" -> reverseDns(params["ip"].orEmpty())
        "net_port_scan" -> portScan(params["host"].orEmpty(), params["ports"].orEmpty())
        "net_http_headers" -> httpHeaders(params["url"].orEmpty())
        "net_latency_ping" -> latencyPing(params["host"].orEmpty(), params["port"].orEmpty())
        "net_tls_cert" -> tlsCert(params["host"].orEmpty())
        "net_redirect_tracer" -> redirectTracer(params["url"].orEmpty())
        "net_subnet_calc" -> subnetCalc(params["cidr"].orEmpty())
        "net_mac_oui" -> macOui(params["mac"].orEmpty())
        "net_connectivity_state" -> connectivityState()
        "net_rdap_whois" -> rdapWhois(params["domain"].orEmpty())
        "net_wol_builder" -> wolSender(params["mac"].orEmpty(), params["broadcast"].orEmpty())
        "net_lan_scan" -> lanDiscovery(params["subnet"].orEmpty())
        else -> ToolExecutionResult(toolId, false, "Unknown network tool: $toolId")
      }
    }.getOrElse { e ->
      ToolExecutionResult(toolId, false, "Error: ${e.message}", rawOutput = e.stackTraceToString().take(800))
    }
    return res.copy(durationMs = System.currentTimeMillis() - start)
  }

  private fun publicIp(): ToolExecutionResult {
    val req = Request.Builder().url("https://api.ipify.org?format=json").get().build()
    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      val ip = runCatching { JSONObject(body).optString("ip") }.getOrDefault(body)
      val rows = mutableListOf("Public IP" to ip, "HTTP Status" to "${resp.code}")
      // Optional geo enrichment via ipwho.is HTTPS
      runCatching {
        val geoReq = Request.Builder().url("https://ipwho.is/$ip").get().build()
        httpClient.newCall(geoReq).execute().use { geoResp ->
          if (geoResp.isSuccessful) {
            val g = JSONObject(geoResp.body?.string().orEmpty())
            if (g.optBoolean("success", false)) {
              rows.add("Country" to g.optString("country"))
              rows.add("City" to g.optString("city"))
              rows.add("ISP" to (g.optJSONObject("connection")?.optString("isp") ?: "-"))
              rows.add("ASN" to (g.optJSONObject("connection")?.optString("asn") ?: "-"))
            }
          }
        }
      }
      return ToolExecutionResult("net_public_ip", resp.isSuccessful, "Public IP: $ip", rows, body)
    }
  }

  private fun localInterfaces(): ToolExecutionResult {
    val rows = mutableListOf<Pair<String, String>>()
    val sb = StringBuilder()
    val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    for (iface in ifaces) {
      if (!iface.isUp) continue
      val addrs = iface.inetAddresses.toList().mapNotNull { it.hostAddress?.substringBefore('%') }
      if (addrs.isNotEmpty()) {
        rows.add("${iface.name} (MTU ${iface.mtu})" to addrs.joinToString(", "))
        sb.appendLine("${iface.name}: up=${iface.isUp} loopback=${iface.isLoopback} mtu=${iface.mtu} -> $addrs")
      }
    }
    return ToolExecutionResult(
      "net_local_interfaces",
      true,
      "${rows.size} active interface(s)",
      rows,
      sb.toString().ifBlank { "No active interfaces" },
    )
  }

  private fun dnsLookup(rawHost: String): ToolExecutionResult {
    val host = rawHost.trim().removePrefix("https://").removePrefix("http://").substringBefore("/")
    require(host.isNotBlank()) { "Host is required" }
    val addrs = InetAddress.getAllByName(host)
    val rows = addrs.mapIndexed { idx, addr ->
      val type = if (addr.address.size == 4) "A (IPv4)" else "AAAA (IPv6)"
      "$type #${idx + 1}" to (addr.hostAddress ?: "")
    }
    return ToolExecutionResult(
      "net_dns_lookup",
      true,
      "$host -> ${addrs.size} record(s)",
      rows,
      addrs.joinToString("\n") { "${it.hostName} -> ${it.hostAddress}" },
    )
  }

  private fun reverseDns(rawIp: String): ToolExecutionResult {
    val ip = rawIp.trim()
    require(ip.isNotBlank()) { "IP is required" }
    val addr = InetAddress.getByName(ip)
    val canonical = addr.canonicalHostName
    return ToolExecutionResult(
      "net_reverse_dns",
      true,
      "$ip -> $canonical",
      listOf("IP" to (addr.hostAddress ?: ip), "Canonical Host" to canonical),
      "$ip PTR $canonical",
    )
  }

  private fun portScan(rawHost: String, rawPorts: String): ToolExecutionResult {
    val host = rawHost.trim()
    require(host.isNotBlank()) { "Host is required" }
    val ports = rawPorts.split(",")
      .mapNotNull { it.trim().toIntOrNull() }
      .filter { it in 1..65535 }
      .distinct()
      .take(25)
    require(ports.isNotEmpty()) { "Provide valid ports (1..65535), max 25 per scan" }

    val rows = mutableListOf<Pair<String, String>>()
    val open = mutableListOf<Int>()
    for (p in ports) {
      val t0 = System.currentTimeMillis()
      val isOpen = runCatching {
        Socket().use { s ->
          s.connect(InetSocketAddress(host, p), 1200)
          true
        }
      }.getOrDefault(false)
      val dt = System.currentTimeMillis() - t0
      if (isOpen) open.add(p)
      rows.add("Port $p" to if (isOpen) "OPEN (${dt}ms)" else "CLOSED / FILTERED")
    }
    return ToolExecutionResult(
      "net_port_scan",
      true,
      "Scanned ${ports.size} ports on $host: ${open.size} open",
      rows,
      rows.joinToString("\n") { "${it.first}: ${it.second}" },
    )
  }

  private fun httpHeaders(rawUrl: String): ToolExecutionResult {
    val url = normalizeHttpUrl(rawUrl)
    val req = Request.Builder().url(url).head().build()
    httpClient.newCall(req).execute().use { resp ->
      val rows = mutableListOf("Status" to "${resp.code} ${resp.message}", "Protocol" to resp.protocol.toString())
      resp.headers.forEach { (k, v) -> rows.add(k to v) }
      return ToolExecutionResult(
        "net_http_headers",
        true,
        "HTTP ${resp.code} from ${URI(url).host}",
        rows,
        rows.joinToString("\n") { "${it.first}: ${it.second}" },
      )
    }
  }

  private fun latencyPing(rawHost: String, rawPort: String): ToolExecutionResult {
    val host = rawHost.trim()
    val port = rawPort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
    require(host.isNotBlank()) { "Host is required" }
    val samples = mutableListOf<Long>()
    repeat(4) {
      val t0 = System.nanoTime()
      Socket().use { s -> s.connect(InetSocketAddress(host, port), 2500) }
      samples.add((System.nanoTime() - t0) / 1_000_000)
    }
    val min = samples.minOrNull() ?: 0L
    val max = samples.maxOrNull() ?: 0L
    val avg = samples.average()
    val rows = listOf(
      "Target" to "$host:$port",
      "Samples (ms)" to samples.joinToString(", "),
      "Min / Avg / Max" to "$min ms / ${"%.1f".format(avg)} ms / $max ms",
    )
    return ToolExecutionResult("net_latency_ping", true, "Avg ${"%.1f".format(avg)} ms ($host:$port)", rows, samples.toString())
  }

  private fun tlsCert(rawHost: String): ToolExecutionResult {
    val host = rawHost.trim().removePrefix("https://").substringBefore("/").substringBefore(":")
    require(host.isNotBlank()) { "Hostname is required" }
    val socket = javax.net.ssl.SSLSocketFactory.getDefault().createSocket(host, 443) as SSLSocket
    socket.soTimeout = 5000
    socket.use { s ->
      s.startHandshake()
      val cert = s.session.peerCertificates.firstOrNull() as? X509Certificate
        ?: error("No X509 certificate returned")
      val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
      }
      val sha256 = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        .joinToString(":") { "%02X".format(it) }
      val sans = runCatching {
        cert.subjectAlternativeNames?.mapNotNull { it.getOrNull(1)?.toString() }?.take(8).orEmpty()
      }.getOrDefault(emptyList())
      val rows = listOf(
        "Subject" to cert.subjectX500Principal.name,
        "Issuer" to cert.issuerX500Principal.name,
        "Valid From" to fmt.format(cert.notBefore),
        "Valid Until" to fmt.format(cert.notAfter),
        "Protocol / Cipher" to "${s.session.protocol} / ${s.session.cipherSuite}",
        "SANs" to sans.joinToString(", ").ifBlank { "-" },
        "SHA-256" to sha256,
      )
      return ToolExecutionResult("net_tls_cert", true, "$host TLS valid until ${fmt.format(cert.notAfter)}", rows, rows.joinToString("\n"))
    }
  }

  private fun redirectTracer(rawUrl: String): ToolExecutionResult {
    var current = normalizeHttpUrl(rawUrl)
    val hops = mutableListOf<Pair<String, String>>()
    for (step in 1..8) {
      val req = Request.Builder().url(current).get().build()
      httpClient.newCall(req).execute().use { resp ->
        hops.add("Hop #$step (${resp.code})" to current)
        val loc = resp.header("Location")
        if (resp.isRedirect && !loc.isNullOrBlank()) {
          current = URI(current).resolve(loc).toString()
        } else {
          return ToolExecutionResult(
            "net_redirect_tracer",
            true,
            "${hops.size} hop(s) -> final HTTP ${resp.code}",
            hops,
            hops.joinToString("\n") { "${it.first}: ${it.second}" },
          )
        }
      }
    }
    return ToolExecutionResult("net_redirect_tracer", true, "Reached max 8 hops", hops, hops.joinToString("\n"))
  }

  private fun subnetCalc(rawCidr: String): ToolExecutionResult {
    val parts = rawCidr.trim().split("/")
    require(parts.size == 2) { "Format must be IPv4/prefix (e.g. 192.168.1.10/24)" }
    val octets = parts[0].split(".").map { it.toInt() }
    require(octets.size == 4 && octets.all { it in 0..255 }) { "Invalid IPv4 address" }
    val prefix = parts[1].toInt()
    require(prefix in 0..32) { "Prefix must be 0..32" }

    val ipInt = (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
    val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
    val network = ipInt and mask
    val broadcast = network or mask.inv()
    val totalIps = 1L shl (32 - prefix)
    val usable = if (prefix >= 31) totalIps else (totalIps - 2).coerceAtLeast(0)

    fun fmtIp(v: Int) = "${(v ushr 24) and 255}.${(v ushr 16) and 255}.${(v ushr 8) and 255}.${v and 255}"
    val rows = listOf(
      "CIDR" to "${fmtIp(network)}/$prefix",
      "Subnet Mask" to fmtIp(mask),
      "Network ID" to fmtIp(network),
      "Broadcast" to fmtIp(broadcast),
      "First / Last Host" to if (prefix <= 30) "${fmtIp(network + 1)} - ${fmtIp(broadcast - 1)}" else fmtIp(network),
      "Total / Usable IPs" to "$totalIps / $usable",
    )
    return ToolExecutionResult("net_subnet_calc", true, "Network ${fmtIp(network)}/$prefix ($usable usable hosts)", rows, rows.joinToString("\n"))
  }

  private fun macOui(rawMac: String): ToolExecutionResult {
    val clean = rawMac.trim().uppercase().replace("-", ":").replace(".", ":")
    val hexOnly = clean.replace(":", "")
    require(hexOnly.length == 12 && hexOnly.all { it in '0'..'9' || it in 'A'..'F' }) {
      "Invalid MAC address (expected 12 hex chars)"
    }
    val normalized = hexOnly.chunked(2).joinToString(":")
    val oui = normalized.take(8)
    val firstByte = hexOnly.take(2).toInt(16)
    val isMulticast = (firstByte and 1) != 0
    val isLocal = (firstByte and 2) != 0
    val knownOui = mapOf(
      "00:50:56" to "VMware",
      "00:0C:29" to "VMware",
      "08:00:27" to "Oracle VirtualBox",
      "B8:27:EB" to "Raspberry Pi Foundation",
      "DC:A6:32" to "Raspberry Pi Trading",
      "3C:22:FB" to "Apple",
      "F0:18:98" to "Apple",
      "00:1A:2B" to "Ayecom / Demo OUI",
      "D8:BB:C1" to "Micro-Star INTL",
    )
    val vendor = knownOui[oui] ?: if (isLocal) "Locally Administered (Randomized MAC)" else "Unknown / Public OUI ($oui)"
    val rows = listOf(
      "Normalized MAC" to normalized,
      "OUI Prefix" to oui,
      "Transmission" to if (isMulticast) "Multicast" else "Unicast",
      "Administration" to if (isLocal) "Locally Administered (LAA)" else "Universally Administered (UAA)",
      "Vendor Match" to vendor,
    )
    return ToolExecutionResult("net_mac_oui", true, "$normalized — $vendor", rows, rows.joinToString("\n"))
  }

  private fun connectivityState(): ToolExecutionResult {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = cm.activeNetwork
    val caps = cm.getNetworkCapabilities(net)
    if (net == null || caps == null) {
      return ToolExecutionResult("net_connectivity_state", true, "Offline / No active network", listOf("Status" to "Disconnected"))
    }
    val transports = buildList {
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
    }.ifEmpty { listOf("Other") }
    val rows = listOf(
      "Transports" to transports.joinToString(" + "),
      "Validated Internet" to caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED).toString(),
      "Not Metered" to caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).toString(),
      "Downstream Est." to "${caps.linkDownstreamBandwidthKbps} kbps",
      "Upstream Est." to "${caps.linkUpstreamBandwidthKbps} kbps",
    )
    return ToolExecutionResult("net_connectivity_state", true, "Connected via ${transports.joinToString("+")}", rows, rows.joinToString("\n"))
  }

  private fun rdapWhois(rawDomain: String): ToolExecutionResult {
    val domain = rawDomain.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore("/")
    require(domain.contains(".")) { "Valid domain required (e.g. cloudflare.com)" }
    val req = Request.Builder().url("https://rdap.org/domain/$domain").get().build()
    httpClient.newCall(req).execute().use { resp ->
      val text = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        return ToolExecutionResult("net_rdap_whois", false, "RDAP HTTP ${resp.code}", rawOutput = text.take(400))
      }
      val json = JSONObject(text)
      val statuses = json.optJSONArray("status")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it) }
      }.orEmpty()
      val events = json.optJSONArray("events")?.let { arr ->
        (0 until arr.length()).map {
          val e = arr.getJSONObject(it)
          e.optString("eventAction") to e.optString("eventDate")
        }
      }.orEmpty()
      val rows = mutableListOf(
        "Domain" to json.optString("ldhName", domain),
        "Handle" to json.optString("handle", "-"),
        "Status" to statuses.joinToString(", ").ifBlank { "-" },
      )
      events.forEach { (k, v) -> rows.add("Event: $k" to v) }
      return ToolExecutionResult("net_rdap_whois", true, "RDAP loaded for $domain", rows, text.take(1500))
    }
  }

  private fun wolSender(rawMac: String, rawBroadcast: String): ToolExecutionResult {
    val hex = rawMac.trim().uppercase().replace(":", "").replace("-", "")
    require(hex.length == 12 && hex.all { it in '0'..'9' || it in 'A'..'F' }) { "Invalid MAC" }
    val macBytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val packetBytes = ByteArray(6 + 16 * 6)
    for (i in 0 until 6) packetBytes[i] = 0xFF.toByte()
    for (i in 0 until 16) System.arraycopy(macBytes, 0, packetBytes, 6 + i * 6, 6)

    val targetIp = rawBroadcast.trim().ifBlank { "255.255.255.255" }
    DatagramSocket().use { socket ->
      socket.broadcast = true
      val pkt = DatagramPacket(packetBytes, packetBytes.size, InetAddress.getByName(targetIp), 9)
      socket.send(pkt)
    }
    return ToolExecutionResult(
      "net_wol_builder",
      true,
      "Sent 102-byte Magic Packet to $rawMac via $targetIp:9",
      listOf("Target MAC" to rawMac, "Broadcast" to "$targetIp:9", "Payload Size" to "102 bytes"),
    )
  }

  private fun normalizeHttpUrl(raw: String): String {
    val trimmed = raw.trim()
    val u = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
    val parsed = URI(u)
    require(parsed.scheme in setOf("http", "https") && !parsed.host.isNullOrBlank()) { "Invalid HTTP/HTTPS URL" }
    return u
  }

  private fun lanDiscovery(rawSubnet: String): ToolExecutionResult {
    val detected = detectActiveIpv4()
    val prefix = normalizeSubnetPrefix(rawSubnet, detected)
      ?: return ToolExecutionResult(
        toolId = "net_lan_scan",
        success = false,
        summary = "Không xác định được dải mạng LAN IPv4 (/24). Hãy nhập dạng 192.168.1",
      )

    val commonPorts = listOf(22, 53, 80, 443, 445, 554, 8000, 8080)
    val pool = Executors.newFixedThreadPool(24)
    val foundHosts = ConcurrentHashMap<Int, Pair<String, List<Int>>>()
    try {
      val tasks = (1..254).map { hostOctet ->
        Callable {
          val ip = "$prefix.$hostOctet"
          val t0 = System.currentTimeMillis()
          val openPorts = mutableListOf<Int>()
          for (port in commonPorts) {
            val ok = runCatching {
              Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), 140)
                true
              }
            }.getOrDefault(false)
            if (ok) openPorts.add(port)
          }
          val reachable = openPorts.isNotEmpty() || runCatching {
            InetAddress.getByName(ip).isReachable(120)
          }.getOrDefault(false)
          if (reachable) {
            val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val hostName = runCatching { InetAddress.getByName(ip).hostName }.getOrDefault(ip)
            val label = buildString {
              if (hostName != ip) append("$hostName • ")
              if (openPorts.isNotEmpty()) append("ports ${openPorts.joinToString(",")}") else append("ICMP/ARP alive")
              append(" (${dt}ms)")
            }
            foundHosts[hostOctet] = label to openPorts
          }
        }
      }
      pool.invokeAll(tasks, 14, TimeUnit.SECONDS)
    } finally {
      pool.shutdownNow()
    }

    val sorted = foundHosts.entries.sortedBy { it.key }
    val rows = mutableListOf(
      "Subnet /24" to "$prefix.0/24",
      "This Device IP" to (detected ?: "-"),
      "Discovered Hosts" to "${sorted.size}",
    )
    sorted.forEach { (octet, pair) ->
      rows.add("$prefix.$octet" to pair.first)
    }
    val raw = sorted.joinToString("\n") { (octet, pair) -> "$prefix.$octet -> ${pair.first}" }
      .ifBlank { "No responsive hosts detected on $prefix.0/24" }
    return ToolExecutionResult(
      toolId = "net_lan_scan",
      success = true,
      summary = "LAN $prefix.0/24: ${sorted.size} thiết bị phản hồi",
      rows = rows,
      rawOutput = raw,
    )
  }

  private fun normalizeSubnetPrefix(rawSubnet: String, detectedIp: String?): String? {
    val clean = rawSubnet.trim().substringBefore("/")
    val source = if (clean.isNotBlank()) clean else detectedIp.orEmpty()
    val parts = source.split(".")
    if (parts.size < 3) return null
    val octets = parts.take(3).map { it.toIntOrNull() ?: return null }
    if (octets.any { it !in 0..255 }) return null
    return octets.joinToString(".")
  }

  companion object {
    fun detectActiveIpv4(): String? {
      val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
      return ifaces
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .mapNotNull { it.hostAddress?.substringBefore('%') }
        .firstOrNull { addr ->
          val parts = addr.split(".")
          parts.size == 4 && !addr.startsWith("127.")
        }
    }
  }
}
