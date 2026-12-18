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

data class NetworkDoctorReport(
  val hasNetwork: Boolean,
  val transports: String,
  val validatedInternet: Boolean,
  val dnsResponsive: Boolean,
  val dnsDetail: String,
  val latencyMs: Long,
  val publicIp: String,
  val ispInfo: String,
  val cloudflareTrace: String,
  val downloadMbps: Double,
  val captivePortalDetected: Boolean,
  val captivePortalDetail: String,
  val summaryVi: String,
  val summaryEn: String,
  val recommendationsVi: List<String>,
  val recommendationsEn: List<String>,
)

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
        "net_doh_lookup" -> dohDnsLookup(params["domain"].orEmpty(), params["type"].orEmpty())
        "net_domain_sec_recon" -> domainEmailAndDnsRecon(params["domain"].orEmpty().ifBlank { params["host"].orEmpty() })
        "net_link_gateway_diag" -> linkGatewayDiag(params["host"].orEmpty())
        "net_captive_http_probe" -> captivePortalProbe()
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

  private fun dohDnsLookup(rawDomain: String, rawType: String): ToolExecutionResult {
    val domain = rawDomain.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore("/")
    require(domain.contains(".")) { "Valid domain required (e.g. cloudflare.com)" }
    val recType = rawType.trim().uppercase().ifBlank { "A" }.let {
      if (it in setOf("A", "AAAA", "MX", "TXT", "NS", "CNAME", "CAA")) it else "A"
    }

    val rows = mutableListOf<Pair<String, String>>()
    val rawSb = StringBuilder()

    // 1. System DNS
    val sysT0 = System.nanoTime()
    val sysIps = runCatching {
      InetAddress.getAllByName(domain).mapNotNull { it.hostAddress }.distinct()
    }.getOrElse { listOf("ERR: ${it.message}") }
    val sysMs = ((System.nanoTime() - sysT0) / 1_000_000L).coerceAtLeast(1L)
    rows.add("System DNS (${sysMs}ms)" to sysIps.joinToString(", "))
    rawSb.appendLine("System DNS ($sysMs ms): $sysIps")

    // 2. Cloudflare & Google DoH JSON API
    val resolvers = listOf(
      "Cloudflare DoH" to "https://cloudflare-dns.com/dns-query?name=$domain&type=$recType",
      "Google DoH" to "https://dns.google/resolve?name=$domain&type=$recType",
    )
    for ((label, url) in resolvers) {
      val t0 = System.nanoTime()
      val resText = runCatching {
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").get().build()
        httpClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) return@use "HTTP ${resp.code}"
          val j = JSONObject(body)
          val ans = j.optJSONArray("Answer")
          if (ans == null || ans.length() == 0) {
            "No records (Status ${j.optInt("Status")})"
          } else {
            (0 until ans.length()).map { idx -> ans.getJSONObject(idx).optString("data") }
              .filter { it.isNotBlank() }
              .distinct()
              .joinToString(", ")
          }
        }
      }.getOrElse { "ERR: ${it.message}" }
      val dt = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
      rows.add("$label ($recType, ${dt}ms)" to resText)
      rawSb.appendLine("$label ($recType, $dt ms): $resText")
    }

    return ToolExecutionResult(
      "net_doh_lookup",
      true,
      "DoH $recType lookup for $domain",
      rows,
      rawSb.toString(),
    )
  }

  private fun querySingleDohAnswers(domain: String, recType: String): List<String> {
    val urls = listOf(
      "https://cloudflare-dns.com/dns-query?name=$domain&type=$recType",
      "https://dns.google/resolve?name=$domain&type=$recType",
    )
    for (url in urls) {
      val list = runCatching {
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").get().build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use emptyList<String>()
          val j = JSONObject(resp.body?.string().orEmpty())
          val ans = j.optJSONArray("Answer") ?: return@use emptyList<String>()
          (0 until ans.length())
            .map { idx -> ans.getJSONObject(idx).optString("data").trim().trim('"') }
            .filter { it.isNotBlank() }
            .distinct()
        }
      }.getOrNull()
      if (list != null) return list
    }
    return emptyList()
  }

  private fun domainEmailAndDnsRecon(rawDomain: String): ToolExecutionResult {
    val domain = rawDomain.trim().lowercase()
      .removePrefix("https://")
      .removePrefix("http://")
      .substringBefore("/")
      .trimEnd('.')
    require(domain.contains(".")) { "Valid public domain required (e.g. github.com)" }

    val txtRecords = querySingleDohAnswers(domain, "TXT")
    val spfRecords = txtRecords.filter { it.contains("v=spf1", ignoreCase = true) }
    val dmarcRecords = querySingleDohAnswers("_dmarc.$domain", "TXT")
      .filter { it.contains("v=dmarc1", ignoreCase = true) }
    val caaRecords = querySingleDohAnswers(domain, "CAA")
    val mxRecords = querySingleDohAnswers(domain, "MX")

    val spfStatus = when {
      spfRecords.isEmpty() -> "WARN: Missing SPF (v=spf1) — spoofable sender policy"
      spfRecords.any { it.contains("+all", ignoreCase = true) } -> "FAIL: Weak SPF (+all allows any sender)"
      spfRecords.any { it.contains("-all", ignoreCase = true) } -> "PASS: Strict SPF (-all)"
      else -> "PASS: Soft-fail/neutral SPF configured"
    }
    val dmarcStatus = when {
      dmarcRecords.isEmpty() -> "WARN: Missing _dmarc.$domain TXT policy"
      dmarcRecords.any { it.contains("p=reject", ignoreCase = true) || it.contains("p=quarantine", ignoreCase = true) } ->
        "PASS: Enforced DMARC (${dmarcRecords.first().take(80)})"
      else -> "WARN: Monitoring-only DMARC (p=none)"
    }
    val caaStatus = if (caaRecords.isNotEmpty()) {
      "PASS: ${caaRecords.take(3).joinToString("; ")}"
    } else {
      "INFO: No CAA records (any public CA may sign certificates)"
    }

    val rows = listOf(
      "Domain" to domain,
      "SPF (Email Auth)" to spfStatus,
      "DMARC (_dmarc)" to dmarcStatus,
      "CAA (Cert Auth)" to caaStatus,
      "MX Records" to mxRecords.take(4).joinToString("; ").ifBlank { "None" },
    )
    val raw = buildString {
      appendLine("Domain Security Posture Recon (Passive DoH): $domain")
      appendLine("- SPF: ${spfRecords.joinToString(" | ").ifBlank { "MISSING" }}")
      appendLine("- DMARC: ${dmarcRecords.joinToString(" | ").ifBlank { "MISSING" }}")
      appendLine("- CAA: ${caaRecords.joinToString(" | ").ifBlank { "MISSING" }}")
      appendLine("- MX: ${mxRecords.joinToString(" | ").ifBlank { "NONE" }}")
    }
    return ToolExecutionResult(
      toolId = "net_domain_sec_recon",
      success = true,
      summary = "SPF/DMARC/CAA recon for $domain",
      rows = rows,
      rawOutput = raw.trim(),
    )
  }

  private fun linkGatewayDiag(rawHost: String): ToolExecutionResult {
    val host = rawHost.trim().removePrefix("https://").removePrefix("http://").substringBefore("/").ifBlank { "1.1.1.1" }
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = cm.activeNetwork
    val lp = cm.getLinkProperties(net)

    val rows = mutableListOf<Pair<String, String>>()
    if (lp != null) {
      rows.add("Interface" to (lp.interfaceName ?: "-"))
      rows.add("DNS Servers" to lp.dnsServers.mapNotNull { it.hostAddress }.joinToString(", ").ifBlank { "-" })
      val gateways = lp.routes.mapNotNull { it.gateway?.hostAddress }.distinct()
      rows.add("Gateways" to gateways.joinToString(", ").ifBlank { "-" })
      rows.add("Domains" to (lp.domains ?: "-"))
      rows.add("HTTP Proxy" to (lp.httpProxy?.let { "${it.host}:${it.port}" } ?: "None"))
    } else {
      rows.add("LinkProperties" to "Unavailable (Offline)")
    }

    // DNS + TCP + TLS timing probe
    val dnsStart = System.nanoTime()
    val resolved = runCatching { InetAddress.getByName(host).hostAddress }.getOrNull()
    val dnsMs = ((System.nanoTime() - dnsStart) / 1_000_000L).coerceAtLeast(1L)
    rows.add("DNS Resolve ($host)" to if (resolved != null) "$resolved (${dnsMs}ms)" else "FAILED (${dnsMs}ms)")

    if (resolved != null) {
      val tcpStart = System.nanoTime()
      val tcpOk = runCatching {
        Socket().use { s -> s.connect(InetSocketAddress(resolved, 443), 3000); true }
      }.getOrDefault(false)
      val tcpMs = ((System.nanoTime() - tcpStart) / 1_000_000L).coerceAtLeast(1L)
      rows.add("TCP :443 Handshake" to if (tcpOk) "OK (${tcpMs}ms)" else "FAILED (${tcpMs}ms)")
    }

    return ToolExecutionResult(
      "net_link_gateway_diag",
      lp != null,
      "Link ${lp?.interfaceName ?: "offline"} • DNS ${dnsMs}ms",
      rows,
      rows.joinToString("\n") { "${it.first}: ${it.second}" },
    )
  }

  private fun captivePortalProbe(): ToolExecutionResult {
    val endpoints = listOf(
      "Google 204" to "https://connectivitycheck.gstatic.com/generate_204",
      "Cloudflare 204" to "https://cp.cloudflare.com/generate_204",
    )
    val rows = mutableListOf<Pair<String, String>>()
    var captiveDetected = false
    var anyReachable = false

    for ((name, url) in endpoints) {
      val t0 = System.nanoTime()
      val res = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
          val dt = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
          if (resp.code == 204) {
            anyReachable = true
            "OK HTTP 204 (${dt}ms)"
          } else if (resp.isRedirect) {
            captiveDetected = true
            "CAPTIVE REDIRECT ${resp.code} -> ${resp.header("Location") ?: "?"}"
          } else {
            captiveDetected = true
            "UNEXPECTED HTTP ${resp.code} (${dt}ms)"
          }
        }
      }.getOrElse { e ->
        "ERR: ${e.message}"
      }
      rows.add(name to res)
    }

    val summary = when {
      captiveDetected -> "Phát hiện Captive Portal / Proxy can thiệp!"
      anyReachable -> "Kết nối Internet thông suốt (No Captive Portal)"
      else -> "Không thể kết nối các máy chủ kiểm tra 204"
    }
    return ToolExecutionResult(
      "net_captive_http_probe",
      anyReachable && !captiveDetected,
      summary,
      rows,
      rows.joinToString("\n") { "${it.first}: ${it.second}" },
    )
  }

  /**
   * Comprehensive one-tap Network Doctor:
   * Checks connectivity, DNS, latency, public IP (ipify + ipwho + Cloudflare trace),
   * download speed, and captive portal, then generates human-readable VI/EN explanations.
   */
  fun runNetworkDoctor(includeSpeedTest: Boolean = true): NetworkDoctorReport {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = cm.activeNetwork
    val caps = cm.getNetworkCapabilities(net)
    val hasNetwork = net != null && caps != null
    val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    val transports = if (caps == null) "Offline" else buildList {
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
    }.ifEmpty { listOf("Other") }.joinToString(" + ")

    // 1. DNS check
    val dnsStart = System.nanoTime()
    val dnsIp = runCatching { InetAddress.getByName("cloudflare.com").hostAddress }.getOrNull()
    val dnsMs = ((System.nanoTime() - dnsStart) / 1_000_000L).coerceAtLeast(1L)
    val dnsOk = !dnsIp.isNullOrBlank()
    val dnsDetail = if (dnsOk) "OK ($dnsIp, ${dnsMs}ms)" else "FAILED (${dnsMs}ms)"

    // 2. TCP Latency to 1.1.1.1:443
    val latStart = System.nanoTime()
    val latOk = runCatching {
      Socket().use { s -> s.connect(InetSocketAddress("1.1.1.1", 443), 2500); true }
    }.getOrDefault(false)
    val latencyMs = if (latOk) ((System.nanoTime() - latStart) / 1_000_000L).coerceAtLeast(1L) else -1L

    // 3. Public IP (ipify) + Geo/ISP (ipwho.is) + Cloudflare Trace
    var publicIp = "-"
    var ispInfo = "-"
    runCatching {
      httpClient.newCall(Request.Builder().url("https://api.ipify.org?format=json").get().build()).execute().use { r ->
        if (r.isSuccessful) {
          publicIp = JSONObject(r.body?.string().orEmpty()).optString("ip", "-")
        }
      }
    }
    if (publicIp != "-" && publicIp.isNotBlank()) {
      runCatching {
        httpClient.newCall(Request.Builder().url("https://ipwho.is/$publicIp").get().build()).execute().use { r ->
          if (r.isSuccessful) {
            val g = JSONObject(r.body?.string().orEmpty())
            if (g.optBoolean("success", false)) {
              val isp = g.optJSONObject("connection")?.optString("isp").orEmpty()
              val country = g.optString("country")
              val city = g.optString("city")
              ispInfo = listOf(isp, city, country).filter { it.isNotBlank() }.joinToString(" • ")
            }
          }
        }
      }
    }
    var cfTrace = "-"
    runCatching {
      httpClient.newCall(Request.Builder().url("https://www.cloudflare.com/cdn-cgi/trace").get().build()).execute().use { r ->
        if (r.isSuccessful) {
          val lines = r.body?.string().orEmpty().lines().associate {
            val idx = it.indexOf('=')
            if (idx > 0) it.substring(0, idx) to it.substring(idx + 1) else "" to ""
          }
          val colo = lines["colo"].orEmpty()
          val loc = lines["loc"].orEmpty()
          val warp = lines["warp"].orEmpty()
          cfTrace = "colo=$colo loc=$loc warp=$warp"
        }
      }
    }

    // 4. Download Speed
    val speedRes = if (includeSpeedTest && hasNetwork) {
      OnlineSpeedAndWebTools.runDownloadSpeedTest(1_000_000L)
    } else {
      SpeedTestResult(false, 0.0, 0L, 0L, 0L, "Skipped")
    }

    // 5. Captive Portal
    val captiveRes = captivePortalProbe()
    val captiveDetected = captiveRes.summary.contains("Captive", ignoreCase = true)

    // 6. Human-friendly VI & EN diagnostics & recommendations (never auto-changes settings)
    val recsVi = mutableListOf<String>()
    val recsEn = mutableListOf<String>()
    if (!hasNetwork) {
      recsVi.add("Bật Wi-Fi hoặc Dữ liệu di động (4G/5G), kiểm tra xem Chế độ máy bay có đang bật không.")
      recsEn.add("Enable Wi-Fi or Mobile Data and ensure Airplane Mode is off.")
    } else {
      if (captiveDetected) {
        recsVi.add("Mạng Wi-Fi yêu cầu đăng nhập qua trang Captive Portal. Hãy mở trình duyệt để xác thực.")
        recsEn.add("Captive portal detected. Open your browser to sign in to the Wi-Fi network.")
      }
      if (!dnsOk) {
        recsVi.add("DNS không phản hồi. Bạn có thể hỏi để bật Local DNS VPN (1.1.1.1) hoặc đổi DNS router.")
        recsEn.add("DNS failed to resolve. Consider enabling Local DNS VPN (1.1.1.1) after confirmation.")
      }
      if (latencyMs > 180 || (speedRes.success && speedRes.downloadMbps < 5.0)) {
        recsVi.add("Độ trễ cao hoặc tốc độ chậm (${"%.1f".format(speedRes.downloadMbps)} Mbps). Thử chuyển sang băng tần Wi-Fi 5GHz hoặc tắt VPN nếu không cần thiết.")
        recsEn.add("High latency or slow download (${"%.1f".format(speedRes.downloadMbps)} Mbps). Try 5GHz Wi-Fi or disabling unused VPN.")
      }
      if (recsVi.isEmpty()) {
        recsVi.add("Kết nối mạng đang hoạt động tốt, DNS và độ trễ ổn định. Không cần thay đổi cài đặt.")
        recsEn.add("Network is healthy with responsive DNS and low latency. No settings changes needed.")
      }
    }

    val summaryVi = when {
      !hasNetwork -> "Thiết bị đang ngoại tuyến (không có kết nối mạng)."
      captiveDetected -> "Có kết nối $transports nhưng bị chặn bởi Captive Portal."
      !dnsOk -> "Có kết nối $transports nhưng DNS không phản hồi."
      else -> "Mạng $transports ổn định • Độ trễ ${latencyMs}ms • Tốc độ ${"%.1f".format(speedRes.downloadMbps)} Mbps • IP $publicIp"
    }
    val summaryEn = when {
      !hasNetwork -> "Device is offline (no active network)."
      captiveDetected -> "Connected via $transports but blocked by Captive Portal."
      !dnsOk -> "Connected via $transports but DNS is not responding."
      else -> "$transports healthy • Latency ${latencyMs}ms • Speed ${"%.1f".format(speedRes.downloadMbps)} Mbps • IP $publicIp"
    }

    return NetworkDoctorReport(
      hasNetwork = hasNetwork,
      transports = transports,
      validatedInternet = validated,
      dnsResponsive = dnsOk,
      dnsDetail = dnsDetail,
      latencyMs = latencyMs,
      publicIp = publicIp,
      ispInfo = ispInfo,
      cloudflareTrace = cfTrace,
      downloadMbps = speedRes.downloadMbps,
      captivePortalDetected = captiveDetected,
      captivePortalDetail = captiveRes.summary,
      summaryVi = summaryVi,
      summaryEn = summaryEn,
      recommendationsVi = recsVi,
      recommendationsEn = recsEn,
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
