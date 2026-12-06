package com.example.tools

import java.util.Base64

enum class PolicyTier {
  T0_READ_ONLY,
  T1_WORKSPACE_WRITE,
  T2_APPROVAL_REQUIRED,
  T3_BLOCKED,
}

data class PolicyRequest(
  val command: String,
  val workspaceRoot: String = "~/vuz-workspace",
  val fromUntrustedSource: Boolean = false,
)

data class PolicyDecision(
  val tier: PolicyTier,
  val allowed: Boolean,
  val blocked: Boolean,
  val requiresApproval: Boolean,
  val requiresStrongConfirm: Boolean,
  val normalizedTokens: List<String>,
  val reasonVi: String,
  val reasonEn: String,
  val requiresPreview: Boolean = false,
)

/**
 * Shell-aware allowlist Policy Engine replacing naive regex blocklist matching.
 * Tokenizes shell input, strips quote/backslash/path obfuscation, rejects subshells,
 * encoded payloads, path traversal, and sensitive directories.
 */
object PolicyEngine {

  private val t0ReadOnlyAllowlist = setOf(
    "ls", "cat", "head", "tail", "grep", "egrep", "fgrep", "wc", "sort", "uniq",
    "pwd", "whoami", "id", "uname", "uptime", "date", "df", "free", "ps",
    "ping", "dig", "nslookup", "traceroute", "tracepath", "ip", "ss", "netstat",
    "echo", "printf", "which", "vuz", "getprop",
  )

  private val t1WorkspaceWriteAllowlist = setOf(
    "mkdir", "touch", "cp", "mv", "tee",
  )

  private val t2ApprovalAllowlist = setOf(
    "pkg", "apt", "pip", "pip3", "python", "python3", "git", "curl", "wget",
    "nmap", "openssl", "tar", "unzip", "zip", "chmod", "chown",
  )

  private val t3ForbiddenCommands = setOf(
    "rm", "rmdir", "shred", "mkfs", "dd", "fdisk", "parted", "su", "sudo",
    "iptables", "ip6tables", "nft", "reboot", "shutdown", "poweroff", "halt",
    "eval", "exec", "insmod", "rmmod", "modprobe", "mount", "umount",
    "ln", "kill", "pkill", "killall", "chroot", "setenforce", "source",
  )

  private val sensitivePathMarkers = listOf(
    "/.ssh", "~/.ssh", "/.gnupg", "~/.gnupg", "termux.properties", "session.token",
    "/etc/shadow", "/etc/passwd", "/data/data/", ".keystore", ".jks", "id_rsa", "id_ed25519",
    "/proc/self", "/dev/block", "/dev/mmcblk", "/dev/nvme", "/dev/sd", "/system/bin",
  )

  fun evaluate(request: PolicyRequest): PolicyDecision {
    val raw = request.command.trim()
    if (raw.isEmpty()) {
      return PolicyDecision(
        tier = PolicyTier.T0_READ_ONLY,
        allowed = true,
        blocked = false,
        requiresApproval = false,
        requiresStrongConfirm = false,
        normalizedTokens = emptyList(),
        reasonVi = "Lệnh trống.",
        reasonEn = "Empty command.",
      )
    }

    // 1. Block fork bombs, control chars, subshells, and unallowlisted variable expansion
    if (raw.contains(":(){") || raw.contains("fork") && raw.contains(":|:&")) {
      return blocked("Phát hiện mẫu fork bomb.", "Fork bomb pattern detected.", emptyList())
    }
    if (containsShellSubstitutionOrRedirect(raw)) {
      return blocked(
        "Bị chặn: Phát hiện thay thế lệnh (\$(), backtick), chuyển hướng (>/<) hoặc mở rộng biến (\${...}) ngoài danh sách cho phép.",
        "Blocked: Command substitution (\$(), backticks), redirection (>/<), or variable expansion (\${...}) is not permitted.",
        emptyList(),
      )
    }

    // 2. Check encoded execution / pipe-to-shell obfuscation
    val lower = raw.lowercase()
    if (Regex("""\bbase64\b.*(-d|--decode)\b""").containsMatchIn(lower) ||
      Regex("""\bxxd\b.*-r\b""").containsMatchIn(lower) ||
      Regex("""\|\s*(ba|z|da)?sh\b""").containsMatchIn(lower) ||
      Regex("""\b(sh|bash|zsh)\s+-c\b""").containsMatchIn(lower)
    ) {
      return blocked(
        "Bị chặn: Phát hiện giải mã Base64/Hex hoặc pipe trực tiếp vào shell.",
        "Blocked: Encoded payload execution or pipe-to-shell pattern detected.",
        emptyList(),
      )
    }

    // 3. Split by chaining operators (; && || | \n) and evaluate EVERY segment
    val segments = splitCommandSegments(raw)
    if (segments.isEmpty()) {
      return blocked("Cú pháp lệnh không hợp lệ.", "Invalid command syntax.", emptyList())
    }

    var worstTier = PolicyTier.T0_READ_ONLY
    val allTokens = mutableListOf<String>()
    var reasonVi = "Mức T0 (Chỉ đọc): Lệnh nằm trong danh sách cho phép."
    var reasonEn = "Tier T0 (Read-only): Allowlisted diagnostic command."

    for (seg in segments) {
      val tokens = tokenizeSegment(seg)
      if (tokens.isEmpty()) continue
      allTokens.addAll(tokens)
      val decision = evaluateSingleSegment(tokens, request)
      if (decision.blocked) return decision
      if (decision.tier.ordinal > worstTier.ordinal) {
        worstTier = decision.tier
        reasonVi = decision.reasonVi
        reasonEn = decision.reasonEn
      }
    }

    // Untrusted data cannot auto-run T1+ without manual approval
    if (request.fromUntrustedSource && worstTier.ordinal >= PolicyTier.T1_WORKSPACE_WRITE.ordinal) {
      return PolicyDecision(
        tier = worstTier,
        allowed = true,
        blocked = false,
        requiresApproval = true,
        requiresStrongConfirm = worstTier == PolicyTier.T3_BLOCKED,
        normalizedTokens = allTokens,
        reasonVi = "Dữ liệu không tin cậy: Bắt buộc người dùng duyệt thủ công ($reasonVi).",
        reasonEn = "Untrusted input context: Manual user approval required ($reasonEn).",
      )
    }

    return PolicyDecision(
      tier = worstTier,
      allowed = worstTier != PolicyTier.T3_BLOCKED,
      blocked = worstTier == PolicyTier.T3_BLOCKED,
      requiresApproval = worstTier.ordinal >= PolicyTier.T2_APPROVAL_REQUIRED.ordinal,
      requiresStrongConfirm = worstTier == PolicyTier.T3_BLOCKED,
      normalizedTokens = allTokens,
      reasonVi = reasonVi,
      reasonEn = reasonEn,
      requiresPreview = worstTier == PolicyTier.T1_WORKSPACE_WRITE,
    )
  }

  private fun evaluateSingleSegment(tokens: List<String>, request: PolicyRequest): PolicyDecision {
    val cmdRaw = tokens.first()
    val cmd = normalizeBinaryName(cmdRaw)

    // Check unquoted variable usage ($VAR) in command or arguments
    if (tokens.any { it.startsWith("$") && it.length > 1 }) {
      return blocked(
        "Bị chặn: Không cho phép dùng biến môi trường (\$VAR) trong lệnh thực thi.",
        "Blocked: Environment variable expansion (\$VAR) is not permitted in commands.",
        tokens,
      )
    }

    // Check path traversal, symlinks & sensitive files across all tokens + base64 decoded payloads
    for (tok in tokens) {
      val tLower = tok.lowercase()
      if (tLower == ".." || tLower.contains("/../") || tLower.startsWith("../") || tLower.endsWith("/..")) {
        return blocked(
          "Bị chặn: Phát hiện đường dẫn thoát khỏi workspace (..).",
          "Blocked: Path traversal (..) outside workspace is forbidden.",
          tokens,
        )
      }
      if (sensitivePathMarkers.any { marker -> tLower.contains(marker) }) {
        return blocked(
          "Bị chặn: Không được phép truy cập thư mục/tệp nhạy cảm ($tok).",
          "Blocked: Access to sensitive path/file ($tok) is forbidden.",
          tokens,
        )
      }
      if (containsSuspiciousBase64Payload(tok)) {
        return blocked(
          "Bị chặn: Phát hiện chuỗi Base64 chứa lệnh nguy hiểm bị che giấu.",
          "Blocked: Obfuscated Base64 payload contains dangerous command patterns.",
          tokens,
        )
      }
    }

    // Forbidden / destructive binaries (covers rm -fr /, rm -r -f /, /bin/rm, r""m, etc.)
    if (cmd in t3ForbiddenCommands || cmd.startsWith("mkfs.")) {
      return blocked(
        "Bị chặn (T3): Lệnh '$cmd' có nguy cơ phá hủy hệ thống hoặc nâng quyền.",
        "Blocked (T3): Destructive or privilege-escalating command '$cmd' is not allowed.",
        tokens,
      )
    }

    if (cmd == "chmod" || cmd == "chown") {
      return PolicyDecision(
        tier = PolicyTier.T2_APPROVAL_REQUIRED,
        allowed = true,
        blocked = false,
        requiresApproval = true,
        requiresStrongConfirm = true,
        normalizedTokens = tokens,
        reasonVi = "T2: Thay đổi quyền tệp ($cmd) cần xác nhận rõ ràng.",
        reasonEn = "T2: File permission change ($cmd) requires explicit confirmation.",
      )
    }

    if (cmd == "pm" && tokens.drop(1).any { it.lowercase() in setOf("uninstall", "disable-user", "clear") }) {
      return blocked(
        "Bị chặn (T3): Lệnh quản lý gói hệ thống '$cmd' bị chặn.",
        "Blocked (T3): System package mutation '$cmd' is blocked.",
        tokens,
      )
    }

    if (cmd in setOf("python", "python3")) {
      val args = tokens.drop(1)
      val diagFlags = setOf("--diag", "--json", "--version", "--help", "-h")
      if (args.firstOrNull() == "vuz.py" && args.drop(1).all { it in diagFlags }) {
        return PolicyDecision(
          tier = PolicyTier.T0_READ_ONLY,
          allowed = true,
          blocked = false,
          requiresApproval = false,
          requiresStrongConfirm = false,
          normalizedTokens = tokens,
          reasonVi = "Mức T0 (Chỉ đọc): Chẩn đoán Vuz CLI an toàn.",
          reasonEn = "Tier T0 (Read-only): Safe Vuz CLI diagnostic command.",
        )
      }
      if (args.any { it == "-c" }) {
        val joined = tokens.joinToString(" ").lowercase()
        val dangerousPy = listOf(
          "os.system", "subprocess", "shutil.rmtree", "os.remove",
          "os.unlink", "pty.spawn", "eval(", "exec(", "__import__",
        )
        if (dangerousPy.any { joined.contains(it) }) {
          return blocked(
            "Bị chặn (T3): Script Python chứa lời gọi hệ thống nguy hiểm.",
            "Blocked (T3): Python inline script contains dangerous system call.",
            tokens,
          )
        }
      }
    }

    if (cmd == "ping" && tokens.drop(1).any { it == "-f" || it == "--flood" }) {
      return blocked(
        "Bị chặn (T3): Không cho phép flood ping (-f).",
        "Blocked (T3): Flood ping (-f) is not permitted.",
        tokens,
      )
    }

    if (cmd in t0ReadOnlyAllowlist) {
      return PolicyDecision(
        tier = PolicyTier.T0_READ_ONLY,
        allowed = true,
        blocked = false,
        requiresApproval = false,
        requiresStrongConfirm = false,
        normalizedTokens = tokens,
        reasonVi = "Mức T0 (Chỉ đọc): Lệnh '$cmd' an toàn.",
        reasonEn = "Tier T0 (Read-only): Safe allowlisted command '$cmd'.",
      )
    }

    if (cmd in t1WorkspaceWriteAllowlist) {
      val outsideWorkspace = tokens.drop(1).any { arg ->
        !arg.startsWith("-") && (arg.startsWith("/") || arg.startsWith("~") && !arg.startsWith(request.workspaceRoot))
      }
      if (outsideWorkspace) {
        return PolicyDecision(
          tier = PolicyTier.T2_APPROVAL_REQUIRED,
          allowed = true,
          blocked = false,
          requiresApproval = true,
          requiresStrongConfirm = false,
          normalizedTokens = tokens,
          reasonVi = "T2: Ghi tệp ngoài workspace cần người dùng duyệt.",
          reasonEn = "T2: Writing outside workspace requires user approval.",
        )
      }
      return PolicyDecision(
        tier = PolicyTier.T1_WORKSPACE_WRITE,
        allowed = true,
        blocked = false,
        requiresApproval = false,
        requiresStrongConfirm = false,
        normalizedTokens = tokens,
        reasonVi = "T1: Thao tác ghi trong workspace ($cmd) kèm xem trước.",
        reasonEn = "T1: Workspace write operation ($cmd) with preview.",
        requiresPreview = true,
      )
    }

    if (cmd in t2ApprovalAllowlist) {
      return PolicyDecision(
        tier = PolicyTier.T2_APPROVAL_REQUIRED,
        allowed = true,
        blocked = false,
        requiresApproval = true,
        requiresStrongConfirm = false,
        normalizedTokens = tokens,
        reasonVi = "T2: Lệnh '$cmd' cài gói/mạng/script cần người dùng duyệt.",
        reasonEn = "T2: Command '$cmd' (package/network/script) requires user approval.",
      )
    }

    // Strict Allowlist: Default-deny any command outside T0/T1/T2 allowlists
    return blocked(
      "Bị chặn (Allowlist): Lệnh '$cmd' không nằm trong danh sách cho phép.",
      "Blocked (Allowlist): Command '$cmd' is not in the permitted allowlist.",
      tokens,
    )
  }

  private fun containsSuspiciousBase64Payload(token: String): Boolean {
    if (token.length < 8 || token.length % 4 != 0) return false
    if (!Regex("^[A-Za-z0-9+/=]+$").matches(token)) return false
    val decoded = runCatching {
      String(Base64.getDecoder().decode(token), Charsets.UTF_8)
    }.getOrNull() ?: return false
    if (decoded.any { it.code < 9 || (it.code in 14..31) }) return false
    val dLower = decoded.lowercase()
    return Regex("""\b(rm|sh|bash|zsh|su|sudo|curl|wget|dd|mkfs|chmod|chown|python|nc|ncat)\b""").containsMatchIn(dLower) ||
      dLower.contains("$(") || dLower.contains("`") || dLower.contains("/etc/shadow")
  }

  private fun normalizeBinaryName(rawToken: String): String {
    val unquoted = rawToken.replace("\"", "").replace("'", "").replace("\\", "")
    return unquoted.substringAfterLast('/').trim().lowercase()
  }

  private fun containsShellSubstitutionOrRedirect(raw: String): Boolean {
    var inSingle = false
    var escaped = false
    var i = 0
    while (i < raw.length) {
      val ch = raw[i]
      if (escaped) {
        escaped = false
        i++
        continue
      }
      if (ch == '\\' && !inSingle) {
        escaped = true
        i++
        continue
      }
      if (ch == '\'') {
        inSingle = !inSingle
        i++
        continue
      }
      if (!inSingle) {
        if (ch == '`') return true
        if (ch == '$' && i + 1 < raw.length && (raw[i + 1] == '(' || raw[i + 1] == '{')) return true
        if (ch == '>' || ch == '<') return true
      }
      i++
    }
    return false
  }

  private fun splitCommandSegments(raw: String): List<String> {
    val segments = mutableListOf<String>()
    val cur = StringBuilder()
    var inSingle = false
    var inDouble = false
    var escaped = false
    var i = 0
    while (i < raw.length) {
      val ch = raw[i]
      if (escaped) {
        cur.append(ch)
        escaped = false
        i++
        continue
      }
      if (ch == '\\' && !inSingle) {
        cur.append(ch)
        escaped = true
        i++
        continue
      }
      if (ch == '\'' && !inDouble) {
        inSingle = !inSingle
        cur.append(ch)
        i++
        continue
      }
      if (ch == '"' && !inSingle) {
        inDouble = !inDouble
        cur.append(ch)
        i++
        continue
      }
      if (!inSingle && !inDouble) {
        if (ch == ';' || ch == '\n' || ch == '|') {
          if (ch == '|' && i + 1 < raw.length && raw[i + 1] == '|') i++
          val s = cur.toString().trim()
          if (s.isNotEmpty()) segments.add(s)
          cur.clear()
          i++
          continue
        }
        if (ch == '&' && i + 1 < raw.length && raw[i + 1] == '&') {
          val s = cur.toString().trim()
          if (s.isNotEmpty()) segments.add(s)
          cur.clear()
          i += 2
          continue
        }
      }
      cur.append(ch)
      i++
    }
    val tail = cur.toString().trim()
    if (tail.isNotEmpty()) segments.add(tail)
    return segments
  }

  private fun tokenizeSegment(segment: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var inSingle = false
    var inDouble = false
    var escaped = false
    var hasToken = false
    for (ch in segment) {
      if (escaped) {
        cur.append(ch)
        escaped = false
        hasToken = true
        continue
      }
      if (ch == '\\' && !inSingle) {
        escaped = true
        hasToken = true
        continue
      }
      if (ch == '\'' && !inDouble) {
        inSingle = !inSingle
        hasToken = true
        continue
      }
      if (ch == '"' && !inSingle) {
        inDouble = !inDouble
        hasToken = true
        continue
      }
      if (!inSingle && !inDouble && ch.isWhitespace()) {
        if (hasToken) {
          out.add(cur.toString())
          cur.clear()
          hasToken = false
        }
        continue
      }
      cur.append(ch)
      hasToken = true
    }
    if (hasToken) out.add(cur.toString())
    return out
  }

  private fun blocked(reasonVi: String, reasonEn: String, tokens: List<String>) = PolicyDecision(
    tier = PolicyTier.T3_BLOCKED,
    allowed = false,
    blocked = true,
    requiresApproval = true,
    requiresStrongConfirm = true,
    normalizedTokens = tokens,
    reasonVi = reasonVi,
    reasonEn = reasonEn,
  )
}
