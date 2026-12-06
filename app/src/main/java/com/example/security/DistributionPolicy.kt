package com.example.security

import com.example.BuildConfig

enum class DistributionChannel(val id: String) {
  DIRECT("direct"),
  STORE("store");

  companion object {
    fun current(): DistributionChannel =
      if (BuildConfig.DISTRIBUTION_CHANNEL.equals("store", ignoreCase = true)) STORE else DIRECT
  }
}

object DistributionPolicy {
  val channel: DistributionChannel
    get() = DistributionChannel.current()

  val isStoreBuild: Boolean
    get() = channel == DistributionChannel.STORE

  /** Self-hosted GitHub OTA APK downloads/installs are only active on Direct builds, never Play Store builds. */
  val allowSelfOtaUpdates: Boolean
    get() = !isStoreBuild

  /** Third-party APK downloader plugins (Termux/Shizuku/Obtainium) are hidden on Play Store builds. */
  val allowThirdPartyApkInstallers: Boolean
    get() = !isStoreBuild

  fun resolveChannel(raw: String): DistributionChannel =
    if (raw.trim().equals("store", ignoreCase = true)) DistributionChannel.STORE else DistributionChannel.DIRECT

  fun allowSelfOtaUpdatesFor(target: DistributionChannel): Boolean = target != DistributionChannel.STORE

  fun allowThirdPartyApkInstallersFor(target: DistributionChannel): Boolean = target != DistributionChannel.STORE
}
