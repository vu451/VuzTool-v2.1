#!/usr/bin/env python3
"""
================================================================
    LOADTEST ULTRA v4.0
    Ultimate HTTP Load Testing Tool
    Platform: Termux Android / Linux / macOS
================================================================

    FEATURES:
    - 6 Load Patterns: Constant, Ramp, Step, Spike, Wave, Burst
    - Circuit Breaker + Auto-Throttle + Graceful Degradation
    - DNS / SSL / TTFB / Bandwidth Diagnostics
    - Neon TUI Dashboard (curses, 5 FPS)
    - Warmup / Cooldown Phases
    - Token Bucket Rate Limiter (anti-spam)
    - Latency Histogram + Percentiles
    - Multi-Method: GET/POST/PUT/PATCH/DELETE/HEAD/OPTIONS
    - Reports: Console + JSON + CSV + HTML
    - Browser-like Headers (bypass basic bot detection)
    - Retry with Exponential Backoff + Jitter
    - Connection Pooling + Keep-Alive
    - Graceful Shutdown (Ctrl+C / q key)
    - Webhook Alerts on lag / high error rate / circuit-breaker trip
      (HMAC-signed, wire-compatible with vuzbot.py's /notify endpoint)
    - Pull Status API (GET /status) for external tools to poll live stats
    - Standalone Monitor Mode: lightweight heartbeat watch (no load
      generated) to catch lag/outage from any cause, including a DDoS
      that isn't coming from this tool

    INSTALL:
        pkg update && pkg install python ncurses
        pip install requests urllib3

    RUN:
        python lt_ultra.py
        python lt_ultra.py -u https://example.com -w 10 -d 60
        python lt_ultra.py --config my_test.json

    AUTHOR: LoadTest Ultra
    VERSION: 4.0.0
    LICENSE: MIT
================================================================
"""

# ═══════════════════════════════════════════════════════════════
#  SECTION 1: IMPORTS
# ═══════════════════════════════════════════════════════════════

from __future__ import annotations

import argparse
import csv
try:
    import curses
except ImportError:
    curses = None  # type: ignore
import hashlib
import hmac
import json
import math
import os
import platform
import random
import signal
import socket
import ssl
import statistics
import sys
import threading
import time
import traceback
from collections import defaultdict, deque
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from enum import Enum, auto
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlparse, urlencode

# Third-party imports with graceful fallback
_REQUESTS_IMPORT_ERROR = None
try:
    import requests
    from requests.adapters import HTTPAdapter
    import urllib3
    urllib3.disable_warnings(urllib3.exceptions.InsecureRequestWarning)
except ImportError as e:
    requests = None  # type: ignore
    HTTPAdapter = None  # type: ignore
    _REQUESTS_IMPORT_ERROR = e


# ═══════════════════════════════════════════════════════════════
#  SECTION 2: CONSTANTS & DEFAULTS
# ═══════════════════════════════════════════════════════════════

APP_NAME = "LOADTEST ULTRA"
APP_VERSION = "4.0.0"
APP_CODENAME = "NEON STORM"
APP_TAGLINE = "Cong cu kiem tra chiu tai HTTP - san sang cho Termux"

# Timing defaults
DEFAULT_TIMEOUT = 20            # seconds per request (increased for slow sites)
DEFAULT_WORKERS = 5             # concurrent workers
DEFAULT_DURATION = 30           # test duration in seconds
DEFAULT_RATE_LIMIT = 0.0        # 0 = unlimited
DEFAULT_WARMUP = 0              # warmup seconds (0 = skip)
DEFAULT_COOLDOWN = 0            # cooldown seconds (0 = skip)

# Limits
MAX_WORKERS_HARD = 1000         # absolute max workers
MAX_DURATION_HARD = 86400       # 24 hours max
MAX_TIMEOUT_HARD = 300          # 5 minutes max per request

# Internal tuning
HISTORY_WINDOW = 600            # sliding window size for rolling stats
TUI_REFRESH_SEC = 0.2          # TUI redraw interval (5 FPS)
COORDINATOR_INTERVAL = 0.5     # scheduler check interval
SPARKLINE_MAX_WIDTH = 55       # max sparkline characters
HISTOGRAM_BINS = 20            # histogram bar count
LOG_MAX_LINES = 100            # max log lines in TUI
RECENT_REQUESTS_SHOW = 10      # show last N requests in TUI

# Browser-like default headers (bypass basic bot detection)
BROWSER_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) "
        "AppleWebKit/537.36 (KHTML, like Gecko) "
        "Chrome/120.0.0.0 Mobile Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7",
    "Accept-Encoding": "gzip, deflate",
    "Connection": "keep-alive",
    "Upgrade-Insecure-Requests": "1",
}


def resolve_secret_env(value: str) -> str:
    """Resolve a secret: '@env:NAME' reads from an environment variable so
    the real value never has to sit in a config file or shell history;
    anything else is used as-is. Same convention as vuzbot.py."""
    if value and value.startswith("@env:"):
        return os.environ.get(value[5:], "")
    return value or ""


# ═══════════════════════════════════════════════════════════════
#  SECTION 3: NEON COLOR IDs (curses color pairs)
# ═══════════════════════════════════════════════════════════════

CLR_TITLE       = 1
CLR_CYAN        = 2
CLR_GREEN       = 3
CLR_PINK        = 4
CLR_YELLOW      = 5
CLR_RED         = 6
CLR_BLUE        = 7
CLR_PURPLE      = 8
CLR_DIM         = 9
CLR_BAR_FILL    = 10
CLR_HEADER_REV  = 11
CLR_WHITE       = 12
CLR_BOLD_CYAN   = 13
CLR_BOLD_GREEN  = 14
CLR_BOLD_RED    = 15


# ═══════════════════════════════════════════════════════════════
#  SECTION 4: ENUMERATIONS
# ═══════════════════════════════════════════════════════════════

class LoadPattern(Enum):
    """How the number of concurrent workers changes over time."""
    CONSTANT = auto()
    RAMP_UP = auto()
    STEP = auto()
    SPIKE = auto()
    WAVE = auto()
    BURST = auto()


class HttpMethod(Enum):
    """Supported HTTP methods."""
    GET = "GET"
    POST = "POST"
    PUT = "PUT"
    PATCH = "PATCH"
    DELETE = "DELETE"
    HEAD = "HEAD"
    OPTIONS = "OPTIONS"


class CircuitState(Enum):
    """Circuit breaker states."""
    CLOSED = auto()
    OPEN = auto()
    HALF_OPEN = auto()


class TestPhase(Enum):
    """Current phase of the test."""
    IDLE = auto()
    PREFLIGHT = auto()
    WARMUP = auto()
    RUNNING = auto()
    COOLDOWN = auto()
    DONE = auto()
    ERROR = auto()


class ConnectionState(Enum):
    """Connection health status."""
    HEALTHY = auto()
    DEGRADED = auto()
    FAILING = auto()
    DEAD = auto()


# ═══════════════════════════════════════════════════════════════
#  SECTION 5: CONFIGURATION DATACLASSES
# ═══════════════════════════════════════════════════════════════

@dataclass
class StepConfig:
    """One step in STEP load pattern."""
    workers: int
    duration_seconds: int


@dataclass
class RetryConfig:
    """Retry behavior configuration."""
    max_retries: int = 2
    backoff_base: float = 0.5
    backoff_multiplier: float = 2.0
    backoff_max: float = 10.0
    jitter: bool = True
    retry_on_status: List[int] = field(default_factory=lambda: [429, 500, 502, 503, 504])


@dataclass
class TestConfig:
    """Complete configuration for one load test session."""

    # --- Target ---
    url: str = ""
    method: HttpMethod = HttpMethod.GET
    headers: Dict[str, str] = field(default_factory=lambda: dict(BROWSER_HEADERS))
    form_data: Dict[str, str] = field(default_factory=dict)
    json_data: Optional[Dict[str, Any]] = None
    raw_body: Optional[str] = None
    content_type: str = "application/x-www-form-urlencoded"
    query_params: Dict[str, str] = field(default_factory=dict)

    # --- Timing ---
    duration_seconds: int = DEFAULT_DURATION
    timeout: int = DEFAULT_TIMEOUT
    think_time_min: float = 0.0
    think_time_max: float = 0.0

    # --- Load pattern ---
    pattern: LoadPattern = LoadPattern.CONSTANT
    workers: int = DEFAULT_WORKERS
    rate_limit_rps: float = DEFAULT_RATE_LIMIT

    # Ramp-up specific
    ramp_seconds: int = 10

    # Step specific
    steps: List[StepConfig] = field(default_factory=lambda: [
        StepConfig(workers=5, duration_seconds=20),
        StepConfig(workers=10, duration_seconds=20),
        StepConfig(workers=20, duration_seconds=20),
    ])

    # Spike specific
    spike_normal: int = 5
    spike_peak: int = 30
    spike_at_second: int = 30
    spike_duration: int = 10

    # Wave specific
    wave_min: int = 2
    wave_max: int = 20
    wave_period: int = 20

    # Burst specific
    burst_size: int = 50
    burst_interval: int = 10
    burst_duration: int = 2

    # --- Resilience ---
    retry: RetryConfig = field(default_factory=RetryConfig)
    follow_redirects: bool = True
    verify_ssl: bool = True
    max_redirects: int = 10

    # --- Advanced features ---
    warmup_seconds: int = DEFAULT_WARMUP
    warmup_workers: int = 1
    cooldown_seconds: int = DEFAULT_COOLDOWN
    auto_throttle: bool = False
    throttle_error_threshold: float = 5.0
    throttle_reduce_factor: float = 0.5
    circuit_breaker_enabled: bool = False
    cb_fail_threshold: int = 10
    cb_reset_timeout: float = 30.0

    # --- Diagnostics ---
    run_dns_check: bool = True
    run_ssl_check: bool = True
    run_connectivity_check: bool = True

    # --- Alerting (push a webhook notification when the target lags,
    #     errors heavily, or the circuit breaker trips) ---
    alert_webhook_url: str = ""
    alert_webhook_secret: str = ""        # supports "@env:NAME"
    alert_latency_ms: float = 0.0         # 0 = disabled; fires when P95 >= this
    alert_error_rate_pct: float = 50.0    # fires when error rate (%) >= this
    alert_cooldown_seconds: int = 60      # kept for future repeat-alert use
    alert_on_complete: bool = False       # send a summary alert when test ends

    # --- Status API (pull): lets another tool (e.g. a notification bot)
    #     poll GET /status for live numbers at any time ---
    status_api_enabled: bool = False
    status_api_host: str = "127.0.0.1"
    status_api_port: int = 8795
    status_api_token: str = ""            # optional bearer token, "@env:NAME"

    # --- Output ---
    output_dir: str = "./lt_ultra_results"
    save_json: bool = True
    save_csv: bool = True
    save_html: bool = False
    verbose_log: bool = False

    def validate(self) -> List[str]:
        """Validate config, return list of error messages."""
        errors = []

        if not self.url or not self.url.strip():
            errors.append("URL khong duoc de trong.")
        elif not self.url.startswith(("http://", "https://")):
            errors.append("URL phai bat dau bang http:// hoac https://")

        if self.workers < 1:
            errors.append("So luong worker phai >= 1.")
        elif self.workers > MAX_WORKERS_HARD:
            errors.append(f"So luong worker toi da la {MAX_WORKERS_HARD}.")

        if self.duration_seconds < 1:
            errors.append("Thoi luong test phai >= 1 giay.")
        elif self.duration_seconds > MAX_DURATION_HARD:
            errors.append(f"Thoi luong test toi da {MAX_DURATION_HARD} giay.")

        if self.timeout < 1:
            errors.append("Timeout phai >= 1 giay.")
        elif self.timeout > MAX_TIMEOUT_HARD:
            errors.append(f"Timeout toi da {MAX_TIMEOUT_HARD} giay.")

        if self.think_time_min < 0 or self.think_time_max < 0:
            errors.append("Think time (thoi gian nghi) khong duoc am.")
        elif self.think_time_min > self.think_time_max:
            errors.append("think_time_min phai nho hon hoac bang think_time_max.")

        if self.pattern == LoadPattern.STEP and not self.steps:
            errors.append("Mau tai STEP can it nhat 1 buoc (step).")

        if self.pattern == LoadPattern.RAMP_UP and self.ramp_seconds < 1:
            errors.append("Thoi gian ramp-up can >= 1 giay.")

        if self.pattern == LoadPattern.WAVE:
            if self.wave_min < 1:
                errors.append("Wave min phai >= 1.")
            if self.wave_max < self.wave_min:
                errors.append("Wave max phai >= wave min.")
            if self.wave_period < 2:
                errors.append("Chu ky wave (wave_period) phai >= 2 giay.")

        if self.pattern == LoadPattern.BURST:
            if self.burst_size < 1:
                errors.append("Burst size phai >= 1.")
            if self.burst_interval < 1:
                errors.append("Khoang cach giua cac burst phai >= 1 giay.")

        if self.rate_limit_rps < 0:
            errors.append("Rate limit (gioi han toc do) khong duoc am.")

        if self.retry.max_retries < 0:
            errors.append("So lan thu lai toi da khong duoc am.")

        if self.alert_latency_ms < 0:
            errors.append("alert_latency_ms khong duoc am.")
        if not (0 <= self.alert_error_rate_pct <= 100):
            errors.append("alert_error_rate_pct phai trong khoang 0-100.")
        if self.alert_cooldown_seconds < 1:
            errors.append("alert_cooldown_seconds phai >= 1.")
        if not (1 <= self.status_api_port <= 65535):
            errors.append("status_api_port phai trong khoang 1-65535.")

        return errors

    def get_effective_url(self) -> str:
        """Return URL with query params appended."""
        if self.query_params:
            separator = "&" if "?" in self.url else "?"
            return self.url + separator + urlencode(self.query_params)
        return self.url

    def to_dict(self) -> dict:
        """Serialize to dictionary."""
        return {
            "url": self.url,
            "method": self.method.value,
            "headers": self.headers,
            "form_data": self.form_data,
            "json_data": self.json_data,
            "raw_body": self.raw_body,
            "content_type": self.content_type,
            "query_params": self.query_params,
            "duration_seconds": self.duration_seconds,
            "timeout": self.timeout,
            "think_time_min": self.think_time_min,
            "think_time_max": self.think_time_max,
            "pattern": self.pattern.name,
            "workers": self.workers,
            "rate_limit_rps": self.rate_limit_rps,
            "ramp_seconds": self.ramp_seconds,
            "steps": [
                {"workers": s.workers, "duration": s.duration_seconds}
                for s in self.steps
            ],
            "spike_normal": self.spike_normal,
            "spike_peak": self.spike_peak,
            "spike_at_second": self.spike_at_second,
            "spike_duration": self.spike_duration,
            "wave_min": self.wave_min,
            "wave_max": self.wave_max,
            "wave_period": self.wave_period,
            "burst_size": self.burst_size,
            "burst_interval": self.burst_interval,
            "burst_duration": self.burst_duration,
            "max_retries": self.retry.max_retries,
            "follow_redirects": self.follow_redirects,
            "verify_ssl": self.verify_ssl,
            "warmup_seconds": self.warmup_seconds,
            "cooldown_seconds": self.cooldown_seconds,
            "auto_throttle": self.auto_throttle,
            "circuit_breaker": self.circuit_breaker_enabled,
            "output_dir": self.output_dir,
            "alert_webhook_url": self.alert_webhook_url,
            "alert_webhook_secret": self.alert_webhook_secret,
            "alert_latency_ms": self.alert_latency_ms,
            "alert_error_rate_pct": self.alert_error_rate_pct,
            "alert_cooldown_seconds": self.alert_cooldown_seconds,
            "alert_on_complete": self.alert_on_complete,
            "status_api_enabled": self.status_api_enabled,
            "status_api_host": self.status_api_host,
            "status_api_port": self.status_api_port,
            "status_api_token": self.status_api_token,
        }

    @classmethod
    def from_dict(cls, d: dict) -> "TestConfig":
        """Deserialize from dictionary."""
        cfg = cls()
        cfg.url = d.get("url", "")
        cfg.method = HttpMethod(d.get("method", "GET"))
        cfg.headers = d.get("headers", dict(BROWSER_HEADERS))
        cfg.form_data = d.get("form_data", {})
        cfg.json_data = d.get("json_data")
        cfg.raw_body = d.get("raw_body")
        cfg.content_type = d.get("content_type", "application/x-www-form-urlencoded")
        cfg.query_params = d.get("query_params", {})
        cfg.duration_seconds = d.get("duration_seconds", DEFAULT_DURATION)
        cfg.timeout = d.get("timeout", DEFAULT_TIMEOUT)
        cfg.think_time_min = d.get("think_time_min", 0.0)
        cfg.think_time_max = d.get("think_time_max", 0.0)
        cfg.pattern = LoadPattern[d.get("pattern", "CONSTANT")]
        cfg.workers = d.get("workers", DEFAULT_WORKERS)
        cfg.rate_limit_rps = d.get("rate_limit_rps", 0.0)
        cfg.ramp_seconds = d.get("ramp_seconds", 10)
        steps_raw = d.get("steps", [])
        cfg.steps = [StepConfig(s["workers"], s["duration"]) for s in steps_raw]
        cfg.spike_normal = d.get("spike_normal", 5)
        cfg.spike_peak = d.get("spike_peak", 30)
        cfg.spike_at_second = d.get("spike_at_second", 30)
        cfg.spike_duration = d.get("spike_duration", 10)
        cfg.wave_min = d.get("wave_min", 2)
        cfg.wave_max = d.get("wave_max", 20)
        cfg.wave_period = d.get("wave_period", 20)
        cfg.burst_size = d.get("burst_size", 50)
        cfg.burst_interval = d.get("burst_interval", 10)
        cfg.burst_duration = d.get("burst_duration", 2)
        retry_cfg = RetryConfig()
        retry_cfg.max_retries = d.get("max_retries", 2)
        cfg.retry = retry_cfg
        cfg.follow_redirects = d.get("follow_redirects", True)
        cfg.verify_ssl = d.get("verify_ssl", True)
        cfg.warmup_seconds = d.get("warmup_seconds", 0)
        cfg.cooldown_seconds = d.get("cooldown_seconds", 0)
        cfg.auto_throttle = d.get("auto_throttle", False)
        cfg.circuit_breaker_enabled = d.get("circuit_breaker", False)
        cfg.output_dir = d.get("output_dir", "./lt_ultra_results")
        cfg.alert_webhook_url = d.get("alert_webhook_url", "")
        cfg.alert_webhook_secret = d.get("alert_webhook_secret", "")
        cfg.alert_latency_ms = d.get("alert_latency_ms", 0.0)
        cfg.alert_error_rate_pct = d.get("alert_error_rate_pct", 50.0)
        cfg.alert_cooldown_seconds = d.get("alert_cooldown_seconds", 60)
        cfg.alert_on_complete = d.get("alert_on_complete", False)
        cfg.status_api_enabled = d.get("status_api_enabled", False)
        cfg.status_api_host = d.get("status_api_host", "127.0.0.1")
        cfg.status_api_port = d.get("status_api_port", 8795)
        cfg.status_api_token = d.get("status_api_token", "")
        return cfg

# ═══════════════════════════════════════════════════════════════
#  SECTION 6: TOKEN BUCKET RATE LIMITER
#  Prevents spam by controlling max requests per second.
#  Thread-safe. If rate=0, no limiting (acquire returns instantly).
# ═══════════════════════════════════════════════════════════════

class TokenBucketRateLimiter:
    """
    Classic token bucket algorithm.
    - Tokens refill at 'rate' per second, up to max 'rate' tokens.
    - Each acquire() consumes 1 token.
    - If bucket empty, caller blocks until token available.
    """

    def __init__(self, rate: float):
        self._rate = rate
        self._tokens = rate if rate > 0 else 0.0
        self._max_tokens = rate if rate > 0 else 0.0
        self._last_refill_time = time.monotonic()
        self._lock = threading.Lock()
        self._total_acquired = 0

    @property
    def enabled(self) -> bool:
        """True if rate limiting is active."""
        return self._rate > 0

    @property
    def total_acquired(self) -> int:
        """Total tokens consumed since creation."""
        return self._total_acquired

    def acquire(self) -> None:
        """
        Block until a token is available, then consume it.
        If rate limiter is disabled (rate=0), returns immediately.
        """
        if not self.enabled:
            return

        while True:
            with self._lock:
                now = time.monotonic()
                elapsed = now - self._last_refill_time

                # Refill tokens based on elapsed time
                new_tokens = elapsed * self._rate
                self._tokens = min(self._max_tokens, self._tokens + new_tokens)
                self._last_refill_time = now

                # Try to consume one token
                if self._tokens >= 1.0:
                    self._tokens -= 1.0
                    self._total_acquired += 1
                    return

            # No token available, sleep briefly and retry
            time.sleep(0.0005)

    def try_acquire(self) -> bool:
        """Non-blocking: returns True if token consumed, False otherwise."""
        if not self.enabled:
            return True

        with self._lock:
            now = time.monotonic()
            elapsed = now - self._last_refill_time
            self._tokens = min(self._max_tokens, self._tokens + elapsed * self._rate)
            self._last_refill_time = now

            if self._tokens >= 1.0:
                self._tokens -= 1.0
                self._total_acquired += 1
                return True
            return False


# ═══════════════════════════════════════════════════════════════
#  SECTION 7: CIRCUIT BREAKER
#  Protects target from being hammered when already failing.
#  State machine: CLOSED -> OPEN -> HALF_OPEN -> CLOSED
# ═══════════════════════════════════════════════════════════════

class CircuitBreaker:
    """
    Circuit breaker pattern implementation.

    CLOSED:    Normal operation. Requests flow freely.
    OPEN:      Too many failures. All requests blocked.
    HALF_OPEN: After reset timeout, allow one probe request.

    Transitions:
    - CLOSED -> OPEN: when consecutive failures >= threshold
    - OPEN -> HALF_OPEN: after reset_timeout seconds
    - HALF_OPEN -> CLOSED: if probe request succeeds
    - HALF_OPEN -> OPEN: if probe request fails
    """

    def __init__(self, fail_threshold: int = 10,
                 reset_timeout: float = 30.0):
        self._state = CircuitState.CLOSED
        self._consecutive_failures = 0
        self._total_failures = 0
        self._total_successes = 0
        self._threshold = fail_threshold
        self._reset_timeout = reset_timeout
        self._last_failure_time = 0.0
        self._last_state_change = time.monotonic()
        self._lock = threading.Lock()

    @property
    def state(self) -> CircuitState:
        """Current circuit state."""
        return self._state

    @property
    def consecutive_failures(self) -> int:
        return self._consecutive_failures

    @property
    def time_in_current_state(self) -> float:
        return time.monotonic() - self._last_state_change

    def record_success(self) -> None:
        """Record a successful request."""
        with self._lock:
            self._total_successes += 1
            self._consecutive_failures = 0
            if self._state != CircuitState.CLOSED:
                self._state = CircuitState.CLOSED
                self._last_state_change = time.monotonic()

    def record_failure(self) -> None:
        """Record a failed request. May trip the breaker."""
        with self._lock:
            self._total_failures += 1
            self._consecutive_failures += 1
            self._last_failure_time = time.monotonic()

            if self._state == CircuitState.HALF_OPEN:
                # Probe failed, go back to OPEN
                self._state = CircuitState.OPEN
                self._last_state_change = time.monotonic()
            elif self._consecutive_failures >= self._threshold:
                # Threshold exceeded, trip the breaker
                self._state = CircuitState.OPEN
                self._last_state_change = time.monotonic()

    def allow_request(self) -> bool:
        """Check whether a request should be allowed right now."""
        with self._lock:
            if self._state == CircuitState.CLOSED:
                return True

            if self._state == CircuitState.OPEN:
                elapsed = time.monotonic() - self._last_failure_time
                if elapsed >= self._reset_timeout:
                    # Timeout passed, transition to HALF_OPEN
                    self._state = CircuitState.HALF_OPEN
                    self._last_state_change = time.monotonic()
                    return True  # Allow one probe
                return False  # Still blocking

            # HALF_OPEN: allow the probe request
            return True

    def reset(self) -> None:
        """Manually reset to CLOSED state."""
        with self._lock:
            self._state = CircuitState.CLOSED
            self._consecutive_failures = 0
            self._last_state_change = time.monotonic()

    def get_stats(self) -> dict:
        """Return circuit breaker statistics."""
        return {
            "state": self._state.name,
            "consecutive_failures": self._consecutive_failures,
            "total_failures": self._total_failures,
            "total_successes": self._total_successes,
            "threshold": self._threshold,
            "reset_timeout": self._reset_timeout,
        }


# ═══════════════════════════════════════════════════════════════
#  SECTION 8: REQUEST RESULT DATACLASS
# ═══════════════════════════════════════════════════════════════

@dataclass
class RequestResult:
    """Complete result of a single HTTP request."""
    timestamp: float              # Unix timestamp when request started
    status_code: int              # HTTP status code (0 = network error)
    elapsed_ms: float             # Total elapsed time in milliseconds
    success: bool                 # True if status < 400
    error_message: Optional[str] = None
    content_length: int = 0       # Response body size in bytes
    worker_id: int = 0            # Which worker thread sent this
    attempt_number: int = 1       # Which attempt (1 = first, 2 = retry, etc.)
    dns_time_ms: float = 0.0     # DNS resolution time
    ssl_time_ms: float = 0.0     # SSL handshake time
    ttfb_ms: float = 0.0         # Time to first byte
    redirect_count: int = 0       # Number of redirects followed
    final_url: str = ""           # Final URL after redirects
    response_headers: Dict[str, str] = field(default_factory=dict)


# ═══════════════════════════════════════════════════════════════
#  SECTION 9: STATISTICS COLLECTOR (Thread-safe)
# ═══════════════════════════════════════════════════════════════

class StatsCollector:
    """
    Thread-safe statistics collector.
    Maintains:
    - Sliding window for rolling/real-time metrics
    - Full history for final report
    - Per-second buckets for sparkline/graph
    - Status code distribution
    - Error message aggregation
    """

    def __init__(self, window_size: int = HISTORY_WINDOW):
        self._lock = threading.RLock()
        self._window: deque = deque(maxlen=window_size)
        self._all_latencies: List[float] = []
        self._total_requests: int = 0
        self._success_count: int = 0
        self._fail_count: int = 0
        self._status_codes: Dict[int, int] = defaultdict(int)
        self._error_messages: Dict[str, int] = defaultdict(int)
        self._bytes_received: int = 0
        self._bytes_sent: int = 0
        self._start_time: Optional[float] = None
        self._stop_time: Optional[float] = None
        self._phase: TestPhase = TestPhase.IDLE

        # Per-second data for graphing
        self._per_second_counts: Dict[int, int] = defaultdict(int)
        self._per_second_success: Dict[int, int] = defaultdict(int)
        self._per_second_fail: Dict[int, int] = defaultdict(int)
        self._per_second_latencies: Dict[int, List[float]] = defaultdict(list)

        # Diagnostics tracking
        self._dns_times: List[float] = []
        self._ssl_times: List[float] = []
        self._ttfb_times: List[float] = []

        # Throttle / circuit state
        self._is_throttled: bool = False
        self._throttle_count: int = 0

        # Retry tracking
        self._total_retries: int = 0
        self._retry_successes: int = 0

    # ---- Lifecycle ----

    def mark_start(self) -> None:
        """Mark the test start time."""
        self._start_time = time.monotonic()
        self._phase = TestPhase.RUNNING

    def mark_stop(self) -> None:
        """Mark the test stop time."""
        self._stop_time = time.monotonic()
        self._phase = TestPhase.DONE

    def set_phase(self, phase: TestPhase) -> None:
        self._phase = phase

    @property
    def phase(self) -> TestPhase:
        return self._phase

    # ---- Throttle state ----

    @property
    def is_throttled(self) -> bool:
        return self._is_throttled

    @is_throttled.setter
    def is_throttled(self, value: bool) -> None:
        if value and not self._is_throttled:
            self._throttle_count += 1
        self._is_throttled = value

    @property
    def throttle_count(self) -> int:
        return self._throttle_count

    # ---- Record a request result ----

    def record(self, result: RequestResult) -> None:
        """Record one request result. Thread-safe."""
        with self._lock:
            self._total_requests += 1
            self._all_latencies.append(result.elapsed_ms)
            self._window.append(result)
            self._status_codes[result.status_code] += 1
            self._bytes_received += result.content_length

            if result.success:
                self._success_count += 1
            else:
                self._fail_count += 1
                if result.error_message:
                    # Truncate long error messages
                    err_key = result.error_message[:100]
                    self._error_messages[err_key] += 1

            # Track retries
            if result.attempt_number > 1:
                self._total_retries += 1
                if result.success:
                    self._retry_successes += 1

            # Diagnostics
            if result.dns_time_ms > 0:
                self._dns_times.append(result.dns_time_ms)
            if result.ssl_time_ms > 0:
                self._ssl_times.append(result.ssl_time_ms)
            if result.ttfb_ms > 0:
                self._ttfb_times.append(result.ttfb_ms)

            # Per-second bucket
            if self._start_time is not None:
                sec_idx = int(result.timestamp - self._start_time)
                self._per_second_counts[sec_idx] += 1
                self._per_second_latencies[sec_idx].append(result.elapsed_ms)
                if result.success:
                    self._per_second_success[sec_idx] += 1
                else:
                    self._per_second_fail[sec_idx] += 1

    # ---- Snapshot methods (called from UI/report threads) ----

    def snapshot_totals(self) -> dict:
        """Get overall totals snapshot."""
        with self._lock:
            elapsed = 0.0
            if self._start_time is not None:
                end = self._stop_time if self._stop_time else time.monotonic()
                elapsed = end - self._start_time
            rps = self._total_requests / elapsed if elapsed > 0 else 0.0
            err_rate = (
                self._fail_count / self._total_requests * 100.0
                if self._total_requests > 0 else 0.0
            )
            return {
                "total": self._total_requests,
                "success": self._success_count,
                "fail": self._fail_count,
                "rps": rps,
                "elapsed_seconds": elapsed,
                "bytes_received": self._bytes_received,
                "bytes_sent": self._bytes_sent,
                "error_rate": err_rate,
                "total_retries": self._total_retries,
                "retry_successes": self._retry_successes,
            }

    def snapshot_latency(self) -> dict:
        """Get latency percentiles snapshot."""
        with self._lock:
            if not self._all_latencies:
                return {
                    "avg": 0.0, "min": 0.0, "max": 0.0,
                    "median": 0.0, "p90": 0.0, "p95": 0.0,
                    "p99": 0.0, "stdev": 0.0,
                }
            sorted_lat = sorted(self._all_latencies)
            n = len(sorted_lat)
            return {
                "avg": statistics.mean(sorted_lat),
                "min": sorted_lat[0],
                "max": sorted_lat[-1],
                "median": statistics.median(sorted_lat),
                "p90": sorted_lat[min(int(n * 0.90), n - 1)],
                "p95": sorted_lat[min(int(n * 0.95), n - 1)],
                "p99": sorted_lat[min(int(n * 0.99), n - 1)],
                "stdev": statistics.stdev(sorted_lat) if n > 1 else 0.0,
            }

    def snapshot_rolling_rps(self, window_sec: int = 5) -> float:
        """RPS over the last window_sec seconds."""
        with self._lock:
            if self._start_time is None:
                return 0.0
            now = time.monotonic()
            current_sec = int(now - self._start_time)
            start_sec = max(0, current_sec - window_sec)
            total_in_window = sum(
                self._per_second_counts.get(s, 0)
                for s in range(start_sec, current_sec + 1)
            )
            actual_window = min(window_sec, current_sec + 1)
            return total_in_window / actual_window if actual_window > 0 else 0.0

    def snapshot_status_codes(self) -> Dict[int, int]:
        with self._lock:
            return dict(self._status_codes)

    def snapshot_errors(self) -> Dict[str, int]:
        with self._lock:
            return dict(self._error_messages)

    def snapshot_per_second(self) -> List[Tuple[int, int, float]]:
        """Returns [(second, request_count, avg_latency_ms), ...]"""
        with self._lock:
            result = []
            for sec in sorted(self._per_second_counts.keys()):
                cnt = self._per_second_counts[sec]
                lats = self._per_second_latencies[sec]
                avg_lat = statistics.mean(lats) if lats else 0.0
                result.append((sec, cnt, avg_lat))
            return result

    def snapshot_recent(self, n: int = 10) -> List[RequestResult]:
        """Get the last N request results."""
        with self._lock:
            items = list(self._window)
            return items[-n:]

    def dns_avg_ms(self) -> float:
        with self._lock:
            return statistics.mean(self._dns_times) if self._dns_times else 0.0

    def ssl_avg_ms(self) -> float:
        with self._lock:
            return statistics.mean(self._ssl_times) if self._ssl_times else 0.0

    def ttfb_avg_ms(self) -> float:
        with self._lock:
            return statistics.mean(self._ttfb_times) if self._ttfb_times else 0.0

    def get_histogram(self, bins: int = HISTOGRAM_BINS) -> List[Tuple[str, int]]:
        """Latency distribution histogram."""
        with self._lock:
            if not self._all_latencies:
                return []
            sorted_lat = sorted(self._all_latencies)
            mn = sorted_lat[0]
            mx = sorted_lat[-1]
            if mx <= mn:
                return [(f"{mn:.0f}ms", len(sorted_lat))]
            step = (mx - mn) / bins
            hist = []
            for i in range(bins):
                lo = mn + i * step
                hi = lo + step
                cnt = sum(1 for x in sorted_lat if lo <= x < hi)
                hist.append((f"{lo:.0f}-{hi:.0f}", cnt))
            return hist

    def get_connection_health(self) -> ConnectionState:
        """Determine overall connection health."""
        with self._lock:
            if self._total_requests == 0:
                return ConnectionState.HEALTHY
            err_rate = self._fail_count / self._total_requests * 100
            if err_rate > 50:
                return ConnectionState.DEAD
            elif err_rate > 20:
                return ConnectionState.FAILING
            elif err_rate > 5:
                return ConnectionState.DEGRADED
            return ConnectionState.HEALTHY

# ═══════════════════════════════════════════════════════════════
#  SECTION 9B: ALERTING (PUSH) - webhook notifications on lag / outage
#  Wire format matches vuzbot.py's /notify endpoint: POST JSON
#  {"text": "...", "ts": <unix seconds>} with header
#  X-Signature: hex(HMAC_SHA256(secret, raw_body)). Point
#  --alert-webhook at e.g. http://127.0.0.1:8790/notify (vuzbot) or any
#  endpoint you control that checks the same signature.
# ═══════════════════════════════════════════════════════════════

class AlertManager:
    """
    Sends webhook alerts when the target looks degraded: lagging
    (high P95 latency), erroring heavily, or the circuit breaker trips.
    Alerts fire on STATE TRANSITIONS only (edge-triggered) so a healthy
    site never gets spammed, and a recovered site gets one "back to
    normal" message. Network failures here are swallowed - an alert must
    never be allowed to interrupt or crash the load test itself.
    """

    def __init__(self, config: "TestConfig"):
        self.url = (config.alert_webhook_url or "").strip()
        self.secret = resolve_secret_env(config.alert_webhook_secret)
        self.cooldown = max(1, int(config.alert_cooldown_seconds))
        self.latency_threshold_ms = float(config.alert_latency_ms)
        self.error_rate_threshold = float(config.alert_error_rate_pct)
        self.enabled = bool(self.url)
        self._current_state = "ok"  # ok | degraded | critical
        self._last_sent: Dict[str, float] = {}
        self._lock = threading.Lock()

    def _cooldown_ok(self, kind: str) -> bool:
        now = time.time()
        with self._lock:
            last = self._last_sent.get(kind, 0.0)
            if now - last < self.cooldown:
                return False
            self._last_sent[kind] = now
            return True

    def send(self, kind: str, text: str, force: bool = False) -> bool:
        """Send one alert. 'kind' buckets the cooldown (e.g. per state).
        Returns True only if the HTTP POST actually went through."""
        if not self.enabled:
            return False
        if not force and not self._cooldown_ok(kind):
            return False
        body = json.dumps(
            {"text": text, "ts": int(time.time())}, ensure_ascii=False
        ).encode("utf-8")
        headers = {"Content-Type": "application/json"}
        if self.secret:
            sig = hmac.new(self.secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
            headers["X-Signature"] = sig
        try:
            requests.post(self.url, data=body, headers=headers, timeout=10)
            return True
        except Exception:
            return False

    def check(self, stats: "StatsCollector",
              circuit_breaker: Optional["CircuitBreaker"], url: str) -> None:
        """Evaluate current health; fire an alert only when the health
        label actually changes (edge-triggered, no spam)."""
        if not self.enabled:
            return
        totals = stats.snapshot_totals()
        if totals["total"] < 10:
            return  # too few samples yet to judge fairly

        lat = stats.snapshot_latency()
        new_state, reason = "ok", ""

        if circuit_breaker is not None and circuit_breaker.state == CircuitState.OPEN:
            new_state = "critical"
            reason = "circuit breaker đã mở (mục tiêu liên tục lỗi)"
        elif totals["error_rate"] >= self.error_rate_threshold:
            new_state = "critical"
            reason = (f"tỉ lệ lỗi {totals['error_rate']:.1f}% "
                      f"(ngưỡng {self.error_rate_threshold:.0f}%)")
        elif self.latency_threshold_ms > 0 and lat["p95"] >= self.latency_threshold_ms:
            new_state = "degraded"
            reason = (f"độ trễ P95 {lat['p95']:.0f}ms "
                      f"(ngưỡng {self.latency_threshold_ms:.0f}ms)")

        if new_state == self._current_state:
            return

        if new_state == "ok":
            text = f"✅ {url} đã ỔN ĐỊNH trở lại."
        elif new_state == "degraded":
            text = f"🟠 {url} có dấu hiệu LAG: {reason}."
        else:
            text = (f"🔴 {url} ĐANG GẶP SỰ CỐ NẶNG "
                    f"(có thể quá tải hoặc đang bị DDoS): {reason}.")
        self.send(f"state:{new_state}", text, force=True)
        self._current_state = new_state

    def send_summary(self, stats: "StatsCollector", url: str) -> None:
        """Optional end-of-test summary alert (config.alert_on_complete)."""
        if not self.enabled:
            return
        t = stats.snapshot_totals()
        lat = stats.snapshot_latency()
        text = (
            f"✅ Test hoàn tất: {url}\n"
            f"Tổng: {t['total']} · Lỗi: {t['error_rate']:.1f}% · "
            f"RPS: {t['rps']:.1f} · P95: {lat['p95']:.0f}ms"
        )
        self.send("test_complete", text, force=True)


# ═══════════════════════════════════════════════════════════════
#  SECTION 9C: STATUS API (PULL) - lets another tool poll live stats
#  Read-only, binds to 127.0.0.1 by default. Only expose it beyond
#  localhost if you put it behind your own tunnel/firewall and set a
#  status_api_token.
# ═══════════════════════════════════════════════════════════════

class StatusAPI:
    """Tiny HTTP server exposing live test stats as JSON (GET /status),
    so an external tool - a dashboard, a notification bot such as
    vuzbot.py - can poll current health at any time instead of relying
    only on pushed alerts."""

    def __init__(self, config: "TestConfig", stats: "StatsCollector",
                 get_health_label):
        self.config = config
        self.stats = stats
        self.get_health_label = get_health_label  # callable -> str
        self.token = resolve_secret_env(config.status_api_token)
        self._httpd: Optional[ThreadingHTTPServer] = None
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        if not self.config.status_api_enabled:
            return
        stats, token, get_label = self.stats, self.token, self.get_health_label

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass  # keep console output clean

            def do_GET(self):
                if self.path.rstrip("/") not in ("", "/status"):
                    self.send_response(404)
                    self.end_headers()
                    return
                if token:
                    got = (self.headers.get("Authorization") or "").replace("Bearer ", "")
                    if not hmac.compare_digest(got, token):
                        self.send_response(401)
                        self.end_headers()
                        return
                totals = stats.snapshot_totals()
                lat = stats.snapshot_latency()
                payload = {
                    "ok": True,
                    "health": get_label(),
                    "totals": totals,
                    "latency_ms": lat,
                    "is_throttled": stats.is_throttled,
                    "generated_at": time.time(),
                }
                body = json.dumps(payload).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        try:
            self._httpd = ThreadingHTTPServer(
                (self.config.status_api_host, self.config.status_api_port), Handler)
        except OSError as e:
            print(f"  ⚠ Không mở được Status API "
                  f"({self.config.status_api_host}:{self.config.status_api_port}): {e}")
            self._httpd = None
            return
        self._thread = threading.Thread(target=self._httpd.serve_forever, daemon=True)
        self._thread.start()
        print(f"  🔌 Status API: http://{self.config.status_api_host}:"
              f"{self.config.status_api_port}/status")

    def stop(self) -> None:
        if self._httpd:
            try:
                self._httpd.shutdown()
                self._httpd.server_close()
            except Exception:
                pass
            self._httpd = None


# ═══════════════════════════════════════════════════════════════
#  SECTION 10: DNS & SSL DIAGNOSTICS
#  Pre-flight checks to verify connectivity before load test.
# ═══════════════════════════════════════════════════════════════

def resolve_dns(url: str) -> Tuple[float, str, str]:
    """
    Resolve hostname to IP address.
    Returns: (time_ms, ip_address, status)
    status: "OK" or "FAILED"
    """
    parsed = urlparse(url)
    host = parsed.hostname or url
    port = parsed.port or (443 if parsed.scheme == "https" else 80)

    t0 = time.perf_counter()
    try:
        # Try to get all addresses
        addr_info = socket.getaddrinfo(host, port)
        elapsed_ms = (time.perf_counter() - t0) * 1000
        if addr_info:
            ip = addr_info[0][4][0]
            return elapsed_ms, ip, "OK"
        return elapsed_ms, "NONE", "FAILED"
    except socket.gaierror as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, f"DNS_ERROR: {e}", "FAILED"
    except Exception as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, f"ERROR: {e}", "FAILED"


def check_ssl_certificate(url: str) -> Tuple[float, str, dict]:
    """
    Perform TLS handshake and inspect certificate.
    Returns: (time_ms, protocol_version, cert_info_dict)
    """
    parsed = urlparse(url)
    host = parsed.hostname or url
    port = parsed.port or 443

    if parsed.scheme != "https":
        return 0.0, "N/A", {"note": "HTTP (no SSL)"}

    cert_info = {}
    t0 = time.perf_counter()
    try:
        ctx = ssl.create_default_context()
        with socket.create_connection((host, port), timeout=15) as sock:
            with ctx.wrap_socket(sock, server_hostname=host) as tls_sock:
                elapsed_ms = (time.perf_counter() - t0) * 1000
                protocol = tls_sock.version() or "UNKNOWN"

                # Get certificate details
                cert = tls_sock.getpeercert()
                if cert:
                    # Extract subject
                    subject_parts = []
                    for rdn in cert.get("subject", ()):
                        for key, val in rdn:
                            if key == "commonName":
                                subject_parts.append(val)
                    cert_info["subject"] = ", ".join(subject_parts) or "?"

                    # Extract issuer
                    issuer_parts = []
                    for rdn in cert.get("issuer", ()):
                        for key, val in rdn:
                            if key in ("organizationName", "commonName"):
                                issuer_parts.append(val)
                    cert_info["issuer"] = ", ".join(issuer_parts) or "?"

                    # Expiry
                    not_after = cert.get("notAfter", "")
                    cert_info["expires"] = not_after

                    # Check if expired
                    if not_after:
                        try:
                            exp_time = ssl.cert_time_to_seconds(not_after)
                            now_time = time.time()
                            days_left = (exp_time - now_time) / 86400
                            cert_info["days_until_expiry"] = int(days_left)
                            cert_info["is_expired"] = days_left < 0
                        except Exception:
                            cert_info["days_until_expiry"] = -1
                else:
                    cert_info["subject"] = "N/A"

                return elapsed_ms, protocol, cert_info

    except ssl.SSLCertVerificationError as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, "CERT_INVALID", {"error": str(e)[:100]}
    except ssl.SSLError as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, "SSL_ERROR", {"error": str(e)[:100]}
    except socket.timeout:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, "TIMEOUT", {"error": "Connection timed out"}
    except Exception as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return elapsed_ms, "ERROR", {"error": str(e)[:100]}


def check_connectivity(url: str, timeout: int = 10,
                       verify_ssl: bool = True) -> Tuple[int, float, dict]:
    """
    Send a single HEAD request to check basic connectivity.
    Returns: (status_code, time_ms, info_dict)
    """
    headers = dict(BROWSER_HEADERS)
    t0 = time.perf_counter()
    try:
        resp = requests.head(
            url,
            timeout=timeout,
            allow_redirects=True,
            verify=verify_ssl,
            headers=headers,
        )
        elapsed_ms = (time.perf_counter() - t0) * 1000
        info = {
            "server": resp.headers.get("Server", "unknown"),
            "content_type": resp.headers.get("Content-Type", "?"),
            "redirects": len(resp.history),
            "final_url": resp.url,
        }
        # Check security headers
        security_headers = [
            "X-Frame-Options",
            "X-Content-Type-Options",
            "Strict-Transport-Security",
            "Content-Security-Policy",
            "X-XSS-Protection",
        ]
        found_sec = [h for h in security_headers if h in resp.headers]
        info["security_headers"] = found_sec

        return resp.status_code, elapsed_ms, info

    except requests.exceptions.SSLError as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return 0, elapsed_ms, {"error": f"SSL: {str(e)[:80]}"}
    except requests.exceptions.ConnectionError as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return 0, elapsed_ms, {"error": f"Connection: {str(e)[:80]}"}
    except requests.exceptions.Timeout:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return 0, elapsed_ms, {"error": "Timeout"}
    except Exception as e:
        elapsed_ms = (time.perf_counter() - t0) * 1000
        return 0, elapsed_ms, {"error": str(e)[:80]}


def run_preflight_checks(config: TestConfig) -> List[str]:
    """
    Run all pre-flight diagnostics.
    Returns list of formatted result lines for display.
    """
    results = []
    results.append("")
    results.append("  ┌─────────────────────────────────────────────┐")
    results.append("  │        KIỂM TRA TRƯỚC KHI CHẠY (PRE-FLIGHT) │")
    results.append("  └─────────────────────────────────────────────┘")
    results.append(f"  Mục tiêu: {config.url}")
    results.append("")

    # 1. DNS Resolution
    if config.run_dns_check:
        dns_ms, ip, status = resolve_dns(config.url)
        icon = "✓" if status == "OK" else "✗"
        results.append(f"  [{icon}] DNS: {ip} ({dns_ms:.1f}ms)")
        if status != "OK":
            results.append(f"      CẢNH BÁO: Phân giải DNS thất bại!")
            results.append(f"      Kiểm tra lại URL hoặc kết nối mạng.")
    results.append("")

    # 2. SSL/TLS Check
    if config.run_ssl_check and config.url.startswith("https"):
        ssl_ms, proto, cert_info = check_ssl_certificate(config.url)
        if "error" in cert_info:
            results.append(f"  [✗] SSL: {proto} ({ssl_ms:.1f}ms)")
            results.append(f"      Lỗi: {cert_info['error']}")
            if not config.verify_ssl:
                results.append(f"      (verify_ssl=False, vẫn sẽ tiếp tục)")
        else:
            results.append(f"  [✓] SSL: {proto} ({ssl_ms:.1f}ms)")
            if cert_info.get("subject"):
                results.append(f"      Chứng chỉ: {cert_info['subject']}")
            if cert_info.get("issuer"):
                results.append(f"      Đơn vị cấp: {cert_info['issuer']}")
            days = cert_info.get("days_until_expiry", -1)
            if days >= 0:
                if days < 7:
                    results.append(f"      ⚠ Sắp hết hạn sau {days} ngày!")
                else:
                    results.append(f"      Còn hạn {days} ngày")
    elif not config.url.startswith("https"):
        results.append("  [-] SSL: Bỏ qua (mục tiêu là HTTP)")
    results.append("")

    # 3. Connectivity Check
    if config.run_connectivity_check:
        status_code, conn_ms, info = check_connectivity(
            config.url, config.timeout, config.verify_ssl
        )
        if status_code > 0:
            icon = "✓" if status_code < 400 else "⚠"
            results.append(f"  [{icon}] HTTP: Mã trạng thái {status_code} ({conn_ms:.1f}ms)")
            results.append(f"      Server: {info.get('server', '?')}")
            if info.get("redirects", 0) > 0:
                results.append(f"      Số lần chuyển hướng: {info['redirects']}")
                results.append(f"      URL cuối cùng: {info.get('final_url', '?')}")
            sec_hdrs = info.get("security_headers", [])
            if sec_hdrs:
                results.append(f"      Security header: tìm thấy {len(sec_hdrs)}")
        else:
            results.append(f"  [✗] HTTP: THẤT BẠI ({conn_ms:.1f}ms)")
            results.append(f"      Lỗi: {info.get('error', 'Không rõ')}")
            results.append("")
            results.append("  GỢI Ý XỬ LÝ:")
            results.append("  - Kiểm tra lại URL có đúng không")
            results.append("  - Thử thêm: --no-verify-ssl")
            results.append("  - Kiểm tra mạng/tường lửa (firewall)")
            results.append("  - Trang có thể chặn request không phải từ trình duyệt")

    results.append("")
    results.append("  ─────────────────────────────────────────────────")
    return results


# ═══════════════════════════════════════════════════════════════
#  SECTION 11: HTTP ENGINE
#  Sends HTTP requests with proper error handling.
#  Uses connection pooling for performance.
# ═══════════════════════════════════════════════════════════════

class HttpEngine:
    """
    HTTP request engine.
    - Manages a requests.Session with connection pooling
    - Handles all HTTP methods
    - Implements retry with exponential backoff + jitter
    - Tracks timing details
    """

    def __init__(self, config: TestConfig):
        self.config = config
        self._session = self._build_session()
        self._request_count = 0

    def _build_session(self) -> requests.Session:
        """Create and configure the HTTP session."""
        if requests is None:
            raise RuntimeError(f"Thiếu thư viện requests/urllib3: {_REQUESTS_IMPORT_ERROR}")
        session = requests.Session()

        # Connection pooling tuned for load testing
        pool_size = min(self.config.workers + 10, 100)
        adapter = HTTPAdapter(
            pool_connections=min(self.config.workers, 50),
            pool_maxsize=pool_size,
            max_retries=0,  # We handle retries ourselves
        )
        session.mount("http://", adapter)
        session.mount("https://", adapter)

        # Set default headers
        session.headers.update(self.config.headers)

        # SSL verification
        session.verify = self.config.verify_ssl

        # Redirect handling
        session.max_redirects = self.config.max_redirects

        return session

    def send_request(self) -> RequestResult:
        """
        Send a single HTTP request.
        Returns RequestResult with timing and status info.
        """
        ts = time.time()
        start = time.perf_counter()

        try:
            response = self._execute()
            elapsed_ms = (time.perf_counter() - start) * 1000

            success = response.status_code < 400
            content_len = len(response.content) if response.content else 0
            redirect_count = len(response.history)

            return RequestResult(
                timestamp=ts,
                status_code=response.status_code,
                elapsed_ms=elapsed_ms,
                success=success,
                content_length=content_len,
                ttfb_ms=elapsed_ms,  # Approximation
                redirect_count=redirect_count,
                final_url=response.url,
            )

        except requests.exceptions.Timeout:
            elapsed_ms = (time.perf_counter() - start) * 1000
            return RequestResult(
                timestamp=ts, status_code=0, elapsed_ms=elapsed_ms,
                success=False, error_message="Hết thời gian chờ (Timeout)",
            )
        except requests.exceptions.ConnectionError as e:
            elapsed_ms = (time.perf_counter() - start) * 1000
            err_msg = str(e)[:120]
            # Provide helpful hints
            if "SSL" in err_msg or "CERTIFICATE" in err_msg:
                err_msg = f"Lỗi SSL (thử thêm --no-verify-ssl): {err_msg[:60]}"
            elif "NameResolutionError" in err_msg:
                err_msg = f"Lỗi phân giải DNS: {err_msg[:60]}"
            return RequestResult(
                timestamp=ts, status_code=0, elapsed_ms=elapsed_ms,
                success=False, error_message=err_msg,
            )
        except requests.exceptions.TooManyRedirects:
            elapsed_ms = (time.perf_counter() - start) * 1000
            return RequestResult(
                timestamp=ts, status_code=0, elapsed_ms=elapsed_ms,
                success=False, error_message="Chuyển hướng quá nhiều lần (TooManyRedirects)",
            )
        except requests.exceptions.RequestException as e:
            elapsed_ms = (time.perf_counter() - start) * 1000
            return RequestResult(
                timestamp=ts, status_code=0, elapsed_ms=elapsed_ms,
                success=False, error_message=str(e)[:120],
            )
        except Exception as e:
            elapsed_ms = (time.perf_counter() - start) * 1000
            return RequestResult(
                timestamp=ts, status_code=0, elapsed_ms=elapsed_ms,
                success=False, error_message=f"Lỗi không xác định: {str(e)[:80]}",
            )

    def _execute(self) -> requests.Response:
        """Execute the actual HTTP request based on config."""
        cfg = self.config
        url = cfg.get_effective_url()
        kwargs = {
            "timeout": cfg.timeout,
            "allow_redirects": cfg.follow_redirects,
        }

        method = cfg.method

        if method == HttpMethod.GET:
            return self._session.get(url, **kwargs)

        elif method == HttpMethod.HEAD:
            return self._session.head(url, **kwargs)

        elif method == HttpMethod.OPTIONS:
            return self._session.options(url, **kwargs)

        elif method == HttpMethod.POST:
            if cfg.json_data is not None:
                return self._session.post(url, json=cfg.json_data, **kwargs)
            elif cfg.raw_body is not None:
                hdrs = {"Content-Type": cfg.content_type}
                return self._session.post(
                    url, data=cfg.raw_body, headers=hdrs, **kwargs
                )
            elif cfg.form_data:
                return self._session.post(url, data=cfg.form_data, **kwargs)
            else:
                return self._session.post(url, **kwargs)

        elif method == HttpMethod.PUT:
            if cfg.json_data is not None:
                return self._session.put(url, json=cfg.json_data, **kwargs)
            return self._session.put(url, data=cfg.form_data, **kwargs)

        elif method == HttpMethod.PATCH:
            if cfg.json_data is not None:
                return self._session.patch(url, json=cfg.json_data, **kwargs)
            return self._session.patch(url, data=cfg.form_data, **kwargs)

        elif method == HttpMethod.DELETE:
            return self._session.delete(url, **kwargs)

        raise ValueError(f"Unsupported HTTP method: {method}")

    def send_with_retry(self) -> RequestResult:
        """
        Send request with retry logic.
        Uses exponential backoff with optional jitter.
        """
        retry_cfg = self.config.retry
        result = self.send_request()
        attempt = 1

        while (not result.success and attempt <= retry_cfg.max_retries):
            # Check if this status code should be retried
            should_retry = (
                result.status_code in retry_cfg.retry_on_status
                or result.status_code == 0  # Network errors
            )
            if not should_retry:
                break

            attempt += 1
            # Calculate backoff delay
            delay = retry_cfg.backoff_base * (
                retry_cfg.backoff_multiplier ** (attempt - 2)
            )
            delay = min(delay, retry_cfg.backoff_max)

            # Add jitter to prevent thundering herd
            if retry_cfg.jitter:
                delay *= (0.5 + random.random())

            time.sleep(delay)

            # Retry the request
            result = self.send_request()
            result.attempt_number = attempt

        return result

    def close(self) -> None:
        """Close the HTTP session and release connections."""
        try:
            self._session.close()
        except Exception:
            pass

# ═══════════════════════════════════════════════════════════════
#  SECTION 12: LOAD SCHEDULER
#  Determines how many workers should be active at any moment.
#  Supports 6 patterns: CONSTANT, RAMP_UP, STEP, SPIKE, WAVE, BURST
# ═══════════════════════════════════════════════════════════════

class LoadScheduler:
    """
    Given elapsed time, returns the target number of concurrent workers.
    The coordinator thread calls this every COORDINATOR_INTERVAL seconds
    and adjusts the actual worker pool accordingly.
    """

    def __init__(self, config: TestConfig):
        self.config = config

    def get_target_workers(self, elapsed_seconds: float) -> int:
        """Calculate target worker count at given elapsed time."""
        cfg = self.config
        pattern = cfg.pattern

        if pattern == LoadPattern.CONSTANT:
            # Fixed number of workers throughout
            return cfg.workers

        elif pattern == LoadPattern.RAMP_UP:
            # Linear increase from 1 to N over ramp_seconds
            if elapsed_seconds >= cfg.ramp_seconds:
                return cfg.workers
            if cfg.ramp_seconds <= 0:
                return cfg.workers
            ratio = elapsed_seconds / cfg.ramp_seconds
            return max(1, int(cfg.workers * ratio))

        elif pattern == LoadPattern.STEP:
            # Discrete steps, each with its own worker count and duration
            cumulative = 0.0
            for step in cfg.steps:
                cumulative += step.duration_seconds
                if elapsed_seconds < cumulative:
                    return step.workers
            # Past all steps: hold last step's worker count
            if cfg.steps:
                return cfg.steps[-1].workers
            return cfg.workers

        elif pattern == LoadPattern.SPIKE:
            # Normal load, then sudden spike, then back to normal
            spike_start = cfg.spike_at_second
            spike_end = spike_start + cfg.spike_duration
            if spike_start <= elapsed_seconds < spike_end:
                return cfg.spike_peak
            return cfg.spike_normal

        elif pattern == LoadPattern.WAVE:
            # Sinusoidal oscillation between min and max
            if cfg.wave_period <= 0:
                return cfg.workers
            phase = (elapsed_seconds % cfg.wave_period) / cfg.wave_period
            sine_value = 0.5 + 0.5 * math.sin(2.0 * math.pi * phase)
            target = cfg.wave_min + (cfg.wave_max - cfg.wave_min) * sine_value
            return max(1, int(target))

        elif pattern == LoadPattern.BURST:
            # Periodic bursts: high load for burst_duration, then low
            if cfg.burst_interval <= 0:
                return cfg.workers
            cycle_position = elapsed_seconds % cfg.burst_interval
            if cycle_position < cfg.burst_duration:
                return cfg.burst_size
            # Between bursts: minimal load
            return max(1, cfg.workers // 5)

        # Fallback
        return cfg.workers

    def get_total_duration(self) -> float:
        """Total test duration in seconds."""
        cfg = self.config
        if cfg.pattern == LoadPattern.STEP and cfg.steps:
            return float(sum(s.duration_seconds for s in cfg.steps))
        return float(cfg.duration_seconds)

    def get_pattern_description(self) -> str:
        """Human-readable description of current pattern."""
        cfg = self.config
        p = cfg.pattern
        if p == LoadPattern.CONSTANT:
            return f"Constant {cfg.workers} workers"
        elif p == LoadPattern.RAMP_UP:
            return f"Ramp 1->{cfg.workers} over {cfg.ramp_seconds}s"
        elif p == LoadPattern.STEP:
            steps_str = " -> ".join(
                f"{s.workers}w/{s.duration_seconds}s" for s in cfg.steps
            )
            return f"Steps: {steps_str}"
        elif p == LoadPattern.SPIKE:
            return (f"Spike: {cfg.spike_normal}w -> {cfg.spike_peak}w "
                    f"at {cfg.spike_at_second}s for {cfg.spike_duration}s")
        elif p == LoadPattern.WAVE:
            return (f"Wave: {cfg.wave_min}-{cfg.wave_max}w "
                    f"period {cfg.wave_period}s")
        elif p == LoadPattern.BURST:
            return (f"Burst: {cfg.burst_size}w every "
                    f"{cfg.burst_interval}s for {cfg.burst_duration}s")
        return "Unknown"


# ═══════════════════════════════════════════════════════════════
#  SECTION 13: WORKER ENGINE
#  Manages the pool of worker threads.
#  Each worker: rate_limit -> think_time -> send_request -> record
# ═══════════════════════════════════════════════════════════════

class WorkerEngine:
    """
    Manages concurrent worker threads.
    - Spawns/removes workers to match scheduler target
    - Each worker runs a loop sending requests
    - Respects rate limiter, circuit breaker, think time
    - Coordinator thread adjusts pool size periodically
    """

    def __init__(self, config: TestConfig, stats: StatsCollector,
                 rate_limiter: TokenBucketRateLimiter,
                 circuit_breaker: Optional[CircuitBreaker] = None):
        self.config = config
        self.stats = stats
        self.rate_limiter = rate_limiter
        self.circuit_breaker = circuit_breaker
        self.http_engine = HttpEngine(config)
        self.scheduler = LoadScheduler(config)

        self._stop_event = threading.Event()
        self._active_workers: Dict[int, threading.Thread] = {}
        self._worker_stop_flags: Dict[int, threading.Event] = {}
        self._worker_counter = 0
        self._lock = threading.Lock()
        self._coordinator_thread: Optional[threading.Thread] = None

    def start(self) -> None:
        """Start the worker engine."""
        self.stats.mark_start()
        self._stop_event.clear()

        # Spawn initial workers
        initial_target = self.scheduler.get_target_workers(0)
        self._ensure_workers(initial_target)

        # Start coordinator thread
        self._coordinator_thread = threading.Thread(
            target=self._coordinator_loop,
            daemon=True,
            name="Coordinator",
        )
        self._coordinator_thread.start()

    def stop(self) -> None:
        """Signal all workers to stop gracefully."""
        self._stop_event.set()
        self.stats.mark_stop()

    def is_stopped(self) -> bool:
        return self._stop_event.is_set()

    @property
    def active_worker_count(self) -> int:
        """Number of currently active worker threads."""
        with self._lock:
            return len(self._active_workers)

    def _coordinator_loop(self) -> None:
        """
        Coordinator: periodically checks elapsed time,
        gets target from scheduler, adjusts worker pool.
        Also handles auto-throttle logic.
        """
        total_duration = self.scheduler.get_total_duration()
        start_time = time.monotonic()

        while not self._stop_event.is_set():
            elapsed = time.monotonic() - start_time

            # Check if test duration exceeded
            if elapsed >= total_duration:
                self.stop()
                break

            # Get target worker count from scheduler
            target = self.scheduler.get_target_workers(elapsed)

            # Auto-throttle: reduce workers if error rate too high
            if self.config.auto_throttle:
                totals = self.stats.snapshot_totals()
                current_error_rate = totals["error_rate"]
                if current_error_rate > self.config.throttle_error_threshold:
                    # Reduce workers by throttle factor
                    target = max(
                        1,
                        int(target * self.config.throttle_reduce_factor)
                    )
                    self.stats.is_throttled = True
                else:
                    self.stats.is_throttled = False

            # Adjust worker pool
            self._ensure_workers(target)

            # Sleep until next check
            time.sleep(COORDINATOR_INTERVAL)

    def _ensure_workers(self, target: int) -> None:
        """Add or remove workers to match target count."""
        with self._lock:
            current = len(self._active_workers)

            if target > current:
                # Need to spawn more workers
                workers_to_add = target - current
                for _ in range(workers_to_add):
                    self._worker_counter += 1
                    wid = self._worker_counter
                    stop_flag = threading.Event()
                    self._worker_stop_flags[wid] = stop_flag

                    t = threading.Thread(
                        target=self._worker_loop,
                        args=(wid, stop_flag),
                        daemon=True,
                        name=f"Worker-{wid}",
                    )
                    self._active_workers[wid] = t
                    t.start()

            elif target < current:
                # Need to remove workers
                workers_to_remove = current - target
                removed = 0
                for wid in list(self._active_workers.keys()):
                    if removed >= workers_to_remove:
                        break
                    # Signal this worker to stop
                    if wid in self._worker_stop_flags:
                        self._worker_stop_flags[wid].set()
                        del self._worker_stop_flags[wid]
                    del self._active_workers[wid]
                    removed += 1

    def _worker_loop(self, worker_id: int, stop_flag: threading.Event) -> None:
        """
        Main loop for a single worker thread.
        Repeats: check circuit -> rate limit -> think time -> send -> record
        """
        while not self._stop_event.is_set() and not stop_flag.is_set():

            # 1. Circuit breaker check
            if self.circuit_breaker is not None:
                if not self.circuit_breaker.allow_request():
                    # Circuit is OPEN, wait and retry
                    time.sleep(0.5)
                    continue

            # 2. Rate limiter (blocks if rate exceeded)
            self.rate_limiter.acquire()

            # Check stop again after potential blocking
            if self._stop_event.is_set() or stop_flag.is_set():
                break

            # 3. Think time (simulate human delay between requests)
            if self.config.think_time_max > 0:
                delay = random.uniform(
                    self.config.think_time_min,
                    self.config.think_time_max,
                )
                time.sleep(delay)
                if self._stop_event.is_set() or stop_flag.is_set():
                    break

            # 4. Send the request (with retry)
            result = self.http_engine.send_with_retry()
            result.worker_id = worker_id

            # 5. Update circuit breaker
            if self.circuit_breaker is not None:
                if result.success:
                    self.circuit_breaker.record_success()
                else:
                    self.circuit_breaker.record_failure()

            # 6. Record in stats
            self.stats.record(result)

    def cleanup(self) -> None:
        """Clean up resources."""
        self.http_engine.close()

    def wait_for_completion(self, timeout: float = 5.0) -> None:
        """Wait for coordinator thread to finish."""
        if self._coordinator_thread and self._coordinator_thread.is_alive():
            self._coordinator_thread.join(timeout=timeout)

# ═══════════════════════════════════════════════════════════════
#  SECTION 14: NEON TUI DASHBOARD
#  Real-time terminal interface using curses.
#  Displays: progress, RPS, latency, status codes, sparkline, log
# ═══════════════════════════════════════════════════════════════

def _fmt_mmss(seconds: float) -> str:
    """Format seconds as M:SS for compact display."""
    seconds = max(0, int(seconds))
    return f"{seconds // 60}:{seconds % 60:02d}"


class NeonDashboard:
    """
    Curses-based neon TUI (da duoc Viet hoa).
    Refreshes at 5 FPS. Shows all real-time metrics.
    Keys: q=dung, r=xoa log
    """

    def __init__(self, config: TestConfig, stats: StatsCollector,
                 worker_engine: WorkerEngine,
                 circuit_breaker: Optional[CircuitBreaker] = None):
        self.config = config
        self.stats = stats
        self.worker_engine = worker_engine
        self.circuit_breaker = circuit_breaker
        self._stop_event = threading.Event()
        self._log_lines: deque = deque(maxlen=LOG_MAX_LINES)
        self._frame = 0
        self._start_datetime = datetime.now()

    def add_log(self, message: str) -> None:
        """Add a timestamped log line."""
        ts = datetime.now().strftime("%H:%M:%S")
        self._log_lines.append(f"[{ts}] {message}")

    def run(self, stdscr) -> None:
        """Main TUI loop. Called via curses.wrapper()."""
        self._setup_colors()
        curses.curs_set(0)       # Hide cursor
        stdscr.nodelay(True)     # Non-blocking getch
        stdscr.timeout(50)       # 50ms timeout for getch

        while not self._stop_event.is_set():
            try:
                self._render(stdscr)
            except curses.error:
                pass  # Terminal resized or other curses issue

            self._frame += 1
            time.sleep(TUI_REFRESH_SEC)

            # Handle keyboard input
            try:
                key = stdscr.getch()
                if key in (ord('q'), ord('Q'), 27):  # q, Q, or ESC
                    self.worker_engine.stop()
                    self._stop_event.set()
                elif key == ord('r') or key == ord('R'):
                    self._log_lines.clear()
                    self.add_log("Đã xóa log")
            except curses.error:
                pass

    def stop(self) -> None:
        """Signal TUI to stop."""
        self._stop_event.set()

    def _setup_colors(self) -> None:
        """Initialize all curses color pairs."""
        curses.start_color()
        curses.use_default_colors()

        curses.init_pair(CLR_TITLE, curses.COLOR_CYAN, curses.COLOR_BLUE)
        curses.init_pair(CLR_CYAN, curses.COLOR_CYAN, -1)
        curses.init_pair(CLR_GREEN, curses.COLOR_GREEN, -1)
        curses.init_pair(CLR_PINK, curses.COLOR_MAGENTA, -1)
        curses.init_pair(CLR_YELLOW, curses.COLOR_YELLOW, -1)
        curses.init_pair(CLR_RED, curses.COLOR_RED, -1)
        curses.init_pair(CLR_BLUE, curses.COLOR_BLUE, -1)
        curses.init_pair(CLR_PURPLE, curses.COLOR_MAGENTA, -1)
        curses.init_pair(CLR_DIM, curses.COLOR_BLACK, curses.COLOR_WHITE)
        curses.init_pair(CLR_BAR_FILL, curses.COLOR_BLACK, curses.COLOR_CYAN)
        curses.init_pair(CLR_HEADER_REV, curses.COLOR_WHITE, curses.COLOR_BLUE)
        curses.init_pair(CLR_WHITE, curses.COLOR_WHITE, -1)
        curses.init_pair(CLR_BOLD_CYAN, curses.COLOR_CYAN, -1)
        curses.init_pair(CLR_BOLD_GREEN, curses.COLOR_GREEN, -1)
        curses.init_pair(CLR_BOLD_RED, curses.COLOR_RED, -1)

    def _safe_addstr(self, scr, row: int, col: int, text: str,
                     attr=0) -> None:
        """Safely add string, ignoring curses errors."""
        try:
            scr.addstr(row, col, text, attr)
        except curses.error:
            pass

    def _render(self, scr) -> None:
        """Render one frame of the TUI."""
        scr.erase()
        h, w = scr.getmaxyx()

        # Minimum terminal size check
        if h < 16 or w < 50:
            self._safe_addstr(scr, 0, 0,
                "Cửa sổ terminal quá nhỏ! Cần tối thiểu 50x16.")
            self._safe_addstr(scr, 1, 0,
                "Phóng to terminal hoặc xoay ngang màn hình điện thoại.")
            scr.refresh()
            return

        row = 0

        # ═══ TITLE BAR (animated neon glow) ═══
        glow_chars = ["~", "*", "+", "~"]
        glow = glow_chars[self._frame % len(glow_chars)]
        title = f" {glow} {APP_NAME} v{APP_VERSION} [{APP_CODENAME}] {glow} "
        title_centered = title.center(w)[:w - 1]
        self._safe_addstr(scr, row, 0, title_centered,
                          curses.color_pair(CLR_TITLE) | curses.A_BOLD)
        row += 1

        # ═══ TARGET INFO ═══
        url_display = self.config.url
        max_url_len = w - 20
        if len(url_display) > max_url_len:
            url_display = url_display[:max_url_len - 3] + "..."
        method_str = self.config.method.value
        self._safe_addstr(scr, row, 1, "MỤC TIÊU",
                          curses.color_pair(CLR_CYAN) | curses.A_BOLD)
        self._safe_addstr(scr, row, 11, f"[{method_str}] {url_display}",
                          curses.color_pair(CLR_WHITE))
        row += 1

        # ═══ PATTERN & STATUS LINE ═══
        pattern_desc = self.worker_engine.scheduler.get_pattern_description()
        total_dur = self.worker_engine.scheduler.get_total_duration()

        status_parts = [f"Mẫu tải: {pattern_desc}"]
        status_parts.append(f"Thời lượng: {_fmt_mmss(total_dur)}")

        # Circuit breaker state
        if self.circuit_breaker:
            cb_state = self.circuit_breaker.state.name
            cb_icon = "●" if cb_state == "CLOSED" else "○"
            status_parts.append(f"Circuit breaker:{cb_icon}{cb_state}")

        # Throttle indicator
        if self.stats.is_throttled:
            status_parts.append("**ĐANG GIẢM TẢI**")

        status_line = "  ".join(status_parts)
        status_color = CLR_RED if self.stats.is_throttled else CLR_YELLOW
        self._safe_addstr(scr, row, 1, status_line[:w - 2],
                          curses.color_pair(status_color))
        row += 1

        # ═══ PROGRESS BAR ═══
        totals = self.stats.snapshot_totals()
        elapsed = totals["elapsed_seconds"]
        progress = min(elapsed / total_dur, 1.0) if total_dur > 0 else 0.0
        bar_width = max(w - 32, 10)
        filled = int(bar_width * progress)
        pct = int(progress * 100)

        bar_str = "=" * filled
        if filled < bar_width:
            bar_str += ">"
            bar_str += " " * (bar_width - filled - 1)

        self._safe_addstr(scr, row, 1, "[",
                          curses.color_pair(CLR_CYAN))
        self._safe_addstr(scr, row, 2, bar_str[:bar_width],
                          curses.color_pair(CLR_BAR_FILL) | curses.A_BOLD)
        self._safe_addstr(scr, row, 2 + bar_width,
                          f"] {pct:3d}% {_fmt_mmss(elapsed)}/{_fmt_mmss(total_dur)}",
                          curses.color_pair(CLR_CYAN))
        row += 2

        # ═══ REQUESTS SECTION ═══
        self._safe_addstr(scr, row, 1, " SỐ LƯỢNG REQUEST ",
                          curses.color_pair(CLR_HEADER_REV) | curses.A_BOLD)
        row += 1

        rolling_rps = self.stats.snapshot_rolling_rps(5)
        active_workers = self.worker_engine.active_worker_count

        line1 = (
            f"Tổng: {totals['total']}   "
            f"Thành công: {totals['success']}   "
            f"Lỗi: {totals['fail']}   "
            f"Đang chạy: {active_workers}"
        )
        self._safe_addstr(scr, row, 3, line1[:w - 4],
                          curses.color_pair(CLR_WHITE))
        row += 1

        err_rate = totals["error_rate"]
        err_color = CLR_RED if err_rate > 5 else CLR_YELLOW if err_rate > 1 else CLR_GREEN
        mb_recv = totals["bytes_received"] / (1024 * 1024)
        line2 = (
            f"RPS(TB): {totals['rps']:.1f}   "
            f"RPS(5s gần nhất): {rolling_rps:.1f}   "
            f"Tỉ lệ lỗi: {err_rate:.2f}%   "
            f"Đã nhận: {mb_recv:.2f}MB   "
            f"Thử lại: {totals['total_retries']}"
        )
        self._safe_addstr(scr, row, 3, line2[:w - 4],
                          curses.color_pair(CLR_CYAN))
        row += 2

        # ═══ LATENCY SECTION ═══
        self._safe_addstr(scr, row, 1, " ĐỘ TRỄ (ms) ",
                          curses.color_pair(CLR_HEADER_REV) | curses.A_BOLD)
        row += 1

        lat = self.stats.snapshot_latency()
        lat_line = (
            f"TB:{lat['avg']:.0f}  Min:{lat['min']:.0f}  "
            f"Max:{lat['max']:.0f}  Trung vị:{lat['median']:.0f}  "
            f"P90:{lat['p90']:.0f}  P95:{lat['p95']:.0f}  "
            f"P99:{lat['p99']:.0f}"
        )
        self._safe_addstr(scr, row, 3, lat_line[:w - 4],
                          curses.color_pair(CLR_YELLOW))
        row += 1

        # DNS/SSL/TTFB diagnostics line
        dns_avg = self.stats.dns_avg_ms()
        ssl_avg = self.stats.ssl_avg_ms()
        ttfb_avg = self.stats.ttfb_avg_ms()
        if dns_avg > 0 or ssl_avg > 0 or ttfb_avg > 0:
            diag_parts = []
            if dns_avg > 0:
                diag_parts.append(f"DNS:{dns_avg:.0f}ms")
            if ssl_avg > 0:
                diag_parts.append(f"SSL:{ssl_avg:.0f}ms")
            if ttfb_avg > 0:
                diag_parts.append(f"TTFB:{ttfb_avg:.0f}ms")
            self._safe_addstr(scr, row, 3, "  ".join(diag_parts),
                              curses.color_pair(CLR_BLUE))
            row += 1
        row += 1

        # ═══ STATUS CODES ═══
        self._safe_addstr(scr, row, 1, " MÃ TRẠNG THÁI (HTTP STATUS) ",
                          curses.color_pair(CLR_HEADER_REV) | curses.A_BOLD)
        row += 1

        codes = self.stats.snapshot_status_codes()
        col = 3
        for code in sorted(codes.keys()):
            cnt = codes[code]
            label = "ERR" if code == 0 else str(code)
            if code == 0 or code >= 400:
                clr = curses.color_pair(CLR_RED)
            elif 200 <= code < 300:
                clr = curses.color_pair(CLR_GREEN)
            elif 300 <= code < 400:
                clr = curses.color_pair(CLR_YELLOW)
            else:
                clr = curses.color_pair(CLR_WHITE)
            self._safe_addstr(scr, row, col, f"{label}:{cnt}", clr)
            col += 12
            if col > w - 15:
                break
        row += 2

        # ═══ RPS SPARKLINE ═══
        self._safe_addstr(scr, row, 1, " BIỂU ĐỒ RPS (gần nhất) ",
                          curses.color_pair(CLR_HEADER_REV) | curses.A_BOLD)
        row += 1

        per_sec = self.stats.snapshot_per_second()
        recent = per_sec[-SPARKLINE_MAX_WIDTH:] if len(per_sec) > SPARKLINE_MAX_WIDTH else per_sec
        if recent:
            max_rps = max(x[1] for x in recent) if recent else 1
            spark_chars = []
            for _, cnt, _ in recent:
                level = cnt / max_rps if max_rps > 0 else 0
                if level > 0.8:
                    spark_chars.append("█")
                elif level > 0.5:
                    spark_chars.append("▄")
                elif level > 0.2:
                    spark_chars.append("▂")
                else:
                    spark_chars.append("·")
            spark_line = "".join(spark_chars)
            self._safe_addstr(scr, row, 3, spark_line[:w - 4],
                              curses.color_pair(CLR_GREEN) | curses.A_BOLD)
        else:
            self._safe_addstr(scr, row, 3, "(đang chờ dữ liệu...)",
                              curses.color_pair(CLR_DIM))
        row += 2

        # ═══ LOG SECTION ═══
        log_space = h - row - 2
        if log_space > 3:
            self._safe_addstr(scr, row, 1,
                              " NHẬT KÝ (q=DỪNG  r=XÓA) ",
                              curses.color_pair(CLR_HEADER_REV) | curses.A_BOLD)
            row += 1
            log_items = list(self._log_lines)[-log_space:]
            for line in log_items:
                self._safe_addstr(scr, row, 2, line[:w - 3],
                                  curses.color_pair(CLR_WHITE))
                row += 1

        # ═══ FOOTER ═══
        footer = f" q:DỪNG | r:XÓA LOG | {APP_NAME} v{APP_VERSION} "
        self._safe_addstr(scr, h - 1, 0, footer.center(w)[:w - 1],
                          curses.color_pair(CLR_DIM))

        scr.refresh()

# ═══════════════════════════════════════════════════════════════
#  SECTION 15: REPORT GENERATOR
#  Generates final reports: Console, JSON, CSV, HTML
# ═══════════════════════════════════════════════════════════════

class ReportGenerator:
    """Generates test reports in multiple formats."""

    def __init__(self, config: TestConfig, stats: StatsCollector):
        self.config = config
        self.stats = stats

    def print_console_report(self) -> None:
        """Print detailed report to console."""
        t = self.stats.snapshot_totals()
        lat = self.stats.snapshot_latency()
        codes = self.stats.snapshot_status_codes()
        errors = self.stats.snapshot_errors()
        W = 66

        print()
        print("╔" + "═" * (W - 2) + "╗")
        print("║" + f"  {APP_NAME} v{APP_VERSION} - KẾT QUẢ TEST".center(W - 2) + "║")
        print("╚" + "═" * (W - 2) + "╝")
        print()
        print(f"  Mục tiêu:       {self.config.url}")
        print(f"  Phương thức:    {self.config.method.value}")
        print(f"  Mẫu tải:        {self.config.pattern.name}")
        print(f"  Thời lượng:     {t['elapsed_seconds']:.1f}s")
        print(f"  Số worker đặt:  {self.config.workers}")
        print(f"  Nền tảng:       {platform.system()} {platform.release()}")
        print()
        print("─" * W)
        print("  TỔNG QUAN")
        print("─" * W)
        print(f"  Tổng số request: {t['total']}")
        print(f"  Thành công:      {t['success']}")
        print(f"  Thất bại:        {t['fail']}")
        print(f"  Tỉ lệ lỗi:       {t['error_rate']:.2f}%")
        print(f"  Thông lượng:     {t['rps']:.2f} req/s")
        print(f"  Dữ liệu nhận:    {t['bytes_received'] / 1024:.1f} KB")
        print(f"  Tổng lần thử lại:{t['total_retries']:>7}")
        print(f"  Thử lại thành công: {t['retry_successes']}")
        print()
        print("─" * W)
        print("  ĐỘ TRỄ (mili giây)")
        print("─" * W)
        print(f"  Trung bình: {lat['avg']:.1f}")
        print(f"  Nhỏ nhất:   {lat['min']:.1f}")
        print(f"  Lớn nhất:   {lat['max']:.1f}")
        print(f"  Trung vị:   {lat['median']:.1f}")
        print(f"  P90:        {lat['p90']:.1f}")
        print(f"  P95:        {lat['p95']:.1f}")
        print(f"  P99:        {lat['p99']:.1f}")
        print(f"  Độ lệch chuẩn: {lat['stdev']:.1f}")
        print()

        # Diagnostics
        dns_avg = self.stats.dns_avg_ms()
        ssl_avg = self.stats.ssl_avg_ms()
        ttfb_avg = self.stats.ttfb_avg_ms()
        if dns_avg > 0 or ssl_avg > 0 or ttfb_avg > 0:
            print("─" * W)
            print("  CHẨN ĐOÁN")
            print("─" * W)
            if dns_avg > 0:
                print(f"  DNS trung bình:  {dns_avg:.1f} ms")
            if ssl_avg > 0:
                print(f"  SSL trung bình:  {ssl_avg:.1f} ms")
            if ttfb_avg > 0:
                print(f"  TTFB trung bình: {ttfb_avg:.1f} ms")
            print()

        print("─" * W)
        print("  MÃ TRẠNG THÁI (HTTP STATUS)")
        print("─" * W)
        for code in sorted(codes.keys()):
            label = "ERR" if code == 0 else str(code)
            count = codes[code]
            pct = count / t['total'] * 100 if t['total'] > 0 else 0
            bar_len = int(pct / 2)
            bar = "█" * bar_len
            print(f"  {label:>5}: {count:>6}  ({pct:5.1f}%)  {bar}")
        print()

        if errors:
            print("─" * W)
            print("  THỐNG KÊ LỖI (top 10)")
            print("─" * W)
            for err, cnt in sorted(errors.items(), key=lambda x: -x[1])[:10]:
                print(f"  [{cnt:>4}x] {err}")
            print()

        # Histogram
        hist = self.stats.get_histogram(HISTOGRAM_BINS)
        if hist:
            print("─" * W)
            print("  BIỂU ĐỒ PHÂN BỐ ĐỘ TRỄ")
            print("─" * W)
            max_cnt = max(x[1] for x in hist) if hist else 1
            bar_width = 35
            for label, cnt in hist:
                bar_len = int(cnt / max_cnt * bar_width) if max_cnt > 0 else 0
                bar = "█" * bar_len + "░" * (bar_width - bar_len)
                print(f"  {label:>12} │{bar}│ {cnt}")
            print()

        # Connection health assessment
        health = self.stats.get_connection_health()
        print("─" * W)
        print("  ĐÁNH GIÁ")
        print("─" * W)
        if health == ConnectionState.HEALTHY:
            print("  ✓ TỐT - mục tiêu chịu tải ổn")
        elif health == ConnectionState.DEGRADED:
            print("  ⚠ SUY GIẢM - có một số lỗi khi chịu tải")
        elif health == ConnectionState.FAILING:
            print("  ✗ ĐANG GẶP SỰ CỐ - mục tiêu đang gặp khó khăn")
        elif health == ConnectionState.DEAD:
            print("  ✗ KHÔNG PHẢN HỒI - mục tiêu gần như không đáp ứng")
        print()
        print("═" * W)

    def save_json_report(self) -> str:
        """Save full report as JSON file."""
        os.makedirs(self.config.output_dir, exist_ok=True)
        ts = datetime.now().strftime("%Y%m%d_%H%M%S")
        path = os.path.join(self.config.output_dir, f"report_{ts}.json")

        t = self.stats.snapshot_totals()
        lat = self.stats.snapshot_latency()
        codes = self.stats.snapshot_status_codes()
        errors = self.stats.snapshot_errors()
        per_sec = self.stats.snapshot_per_second()

        report = {
            "meta": {
                "tool": f"{APP_NAME} v{APP_VERSION}",
                "codename": APP_CODENAME,
                "generated_at": datetime.now().isoformat(),
                "platform": f"{platform.system()} {platform.release()}",
                "python": platform.python_version(),
                "config": self.config.to_dict(),
            },
            "summary": {
                "total_requests": t["total"],
                "success": t["success"],
                "fail": t["fail"],
                "error_rate_pct": round(t["error_rate"], 2),
                "rps": round(t["rps"], 2),
                "duration_seconds": round(t["elapsed_seconds"], 1),
                "bytes_received": t["bytes_received"],
                "total_retries": t["total_retries"],
            },
            "latency_ms": {k: round(v, 1) for k, v in lat.items()},
            "diagnostics": {
                "dns_avg_ms": round(self.stats.dns_avg_ms(), 1),
                "ssl_avg_ms": round(self.stats.ssl_avg_ms(), 1),
                "ttfb_avg_ms": round(self.stats.ttfb_avg_ms(), 1),
            },
            "status_codes": {str(k): v for k, v in codes.items()},
            "errors": errors,
            "connection_health": self.stats.get_connection_health().name,
            "per_second": [
                {
                    "second": s,
                    "requests": c,
                    "avg_latency_ms": round(a, 1),
                }
                for s, c, a in per_sec
            ],
        }

        with open(path, "w", encoding="utf-8") as f:
            json.dump(report, f, indent=2, ensure_ascii=False)
        return path

    def save_csv_report(self) -> str:
        """Save per-second data as CSV."""
        os.makedirs(self.config.output_dir, exist_ok=True)
        ts = datetime.now().strftime("%Y%m%d_%H%M%S")
        path = os.path.join(self.config.output_dir, f"per_second_{ts}.csv")

        per_sec = self.stats.snapshot_per_second()
        with open(path, "w", newline="", encoding="utf-8") as f:
            writer = csv.writer(f)
            writer.writerow([
                "second", "requests", "avg_latency_ms"
            ])
            for s, c, a in per_sec:
                writer.writerow([s, c, f"{a:.1f}"])
        return path

    def save_html_report(self) -> str:
        """Save a simple HTML report."""
        os.makedirs(self.config.output_dir, exist_ok=True)
        ts = datetime.now().strftime("%Y%m%d_%H%M%S")
        path = os.path.join(self.config.output_dir, f"report_{ts}.html")

        t = self.stats.snapshot_totals()
        lat = self.stats.snapshot_latency()
        codes = self.stats.snapshot_status_codes()

        html = f"""<!DOCTYPE html>
<html>
<head>
    <title>{APP_NAME} Report</title>
    <style>
        body {{ font-family: monospace; background: #0a0a0a; color: #0ff; padding: 20px; }}
        h1 {{ color: #f0f; text-shadow: 0 0 10px #f0f; }}
        table {{ border-collapse: collapse; width: 100%; }}
        th, td {{ border: 1px solid #0ff; padding: 8px; text-align: left; }}
        th {{ background: #111; color: #0f0; }}
        .ok {{ color: #0f0; }}
        .err {{ color: #f00; }}
    </style>
</head>
<body>
    <h1>{APP_NAME} v{APP_VERSION}</h1>
    <p>Thời điểm tạo: {datetime.now().isoformat()}</p>
    <p>Mục tiêu: {self.config.url}</p>
    <h2>Tổng quan</h2>
    <table>
        <tr><th>Chỉ số</th><th>Giá trị</th></tr>
        <tr><td>Tổng số request</td><td>{t['total']}</td></tr>
        <tr><td class="ok">Thành công</td><td class="ok">{t['success']}</td></tr>
        <tr><td class="err">Thất bại</td><td class="err">{t['fail']}</td></tr>
        <tr><td>Tỉ lệ lỗi</td><td>{t['error_rate']:.2f}%</td></tr>
        <tr><td>RPS</td><td>{t['rps']:.2f}</td></tr>
        <tr><td>Thời lượng</td><td>{t['elapsed_seconds']:.1f}s</td></tr>
    </table>
    <h2>Độ trễ (ms)</h2>
    <table>
        <tr><th>TB</th><th>Min</th><th>Max</th><th>Trung vị</th>
            <th>P90</th><th>P95</th><th>P99</th></tr>
        <tr>
            <td>{lat['avg']:.0f}</td><td>{lat['min']:.0f}</td>
            <td>{lat['max']:.0f}</td><td>{lat['median']:.0f}</td>
            <td>{lat['p90']:.0f}</td><td>{lat['p95']:.0f}</td>
            <td>{lat['p99']:.0f}</td>
        </tr>
    </table>
    <h2>Mã trạng thái</h2>
    <table>
        <tr><th>Mã</th><th>Số lượng</th></tr>
"""
        for code in sorted(codes.keys()):
            label = "ERR" if code == 0 else str(code)
            cls = "err" if code == 0 or code >= 400 else "ok"
            html += f'        <tr><td class="{cls}">{label}</td><td>{codes[code]}</td></tr>\n'

        html += """    </table>
</body>
</html>"""

        with open(path, "w", encoding="utf-8") as f:
            f.write(html)
        return path

# ═══════════════════════════════════════════════════════════════
#  SECTION 16: INTERACTIVE CONFIGURATION
#  Step-by-step menu when run without CLI arguments.
# ═══════════════════════════════════════════════════════════════

def print_banner() -> None:
    """Print the startup banner."""
    W = 64  # inner width between the two border columns
    lines = [
        "",
        " ██╗      ██████╗ ██████╗ ███████╗███████╗███████╗████████╗",
        " ██║     ██╔═══██╗██╔══██╗██╔════╝██╔════╝██╔════╝╚══██╔══╝",
        " ██║     ██║   ██║██║  ██║█████╗  ███████╗███████╗   ██║   ",
        " ██║     ██║   ██║██║  ██║██╔══╝  ╚════██║╚════██║   ██║   ",
        " ███████╗╚██████╔╝██████╔╝███████╗███████║███████║   ██║   ",
        " ╚══════╝ ╚═════╝ ╚═════╝ ╚══════╝╚══════╝╚══════╝   ╚═╝   ",
        "",
        f" {APP_NAME} v{APP_VERSION} [{APP_CODENAME}]",
        f" {APP_TAGLINE}",
        " Nền tảng: Termux / Linux / macOS",
        "",
    ]
    out = ["╔" + "═" * W + "╗"]
    for ln in lines:
        out.append("║" + ln.ljust(W)[:W] + "║")
    out.append("╚" + "═" * W + "╝")
    print("\n" + "\n".join(out) + "\n")


def ask_str(prompt: str, default: str) -> str:
    """Ask for string input with default."""
    try:
        val = input(f"  {prompt} [{default}]: ").strip()
        return val if val else default
    except (EOFError, KeyboardInterrupt):
        return default


def ask_int(prompt: str, default: int) -> int:
    """Ask for integer input with default."""
    try:
        val = input(f"  {prompt} [{default}]: ").strip()
        return int(val) if val else default
    except (ValueError, EOFError, KeyboardInterrupt):
        return default


def ask_float(prompt: str, default: float) -> float:
    """Ask for float input with default."""
    try:
        val = input(f"  {prompt} [{default}]: ").strip()
        return float(val) if val else default
    except (ValueError, EOFError, KeyboardInterrupt):
        return default


def ask_yesno(prompt: str, default: bool = False) -> bool:
    """Ask yes/no question."""
    df = "y" if default else "n"
    try:
        val = input(f"  {prompt} (y/n) [{df}]: ").strip().lower()
        if not val:
            return default
        return val in ("y", "yes", "1", "true")
    except (EOFError, KeyboardInterrupt):
        return default


def interactive_configure(cfg: TestConfig) -> TestConfig:
    """Interactive step-by-step configuration."""
    print("\n── CẤU HÌNH ──────────────────────────────────────────────\n")

    # URL
    print("  Nhập URL bạn muốn kiểm tra chịu tải.")
    print("  Ví dụ:")
    print("    https://example.com")
    print("    https://script.google.com/macros/s/XXXX/exec")
    print("    http://127.0.0.1:8080")
    print()
    cfg.url = ask_str("URL mục tiêu", cfg.url)

    # Method
    print()
    print("  Phương thức HTTP:")
    print("    1 = GET     (tải trang, không gửi dữ liệu)")
    print("    2 = POST    (gửi form/dữ liệu)")
    print("    3 = PUT     (cập nhật tài nguyên)")
    print("    4 = PATCH   (cập nhật một phần)")
    print("    5 = DELETE  (xóa tài nguyên)")
    print("    6 = HEAD    (chỉ lấy header)")
    print("    7 = OPTIONS (kiểm tra phương thức được phép)")
    m = ask_str("Chọn (1-7)", "1")
    method_map = {
        "1": HttpMethod.GET, "2": HttpMethod.POST,
        "3": HttpMethod.PUT, "4": HttpMethod.PATCH,
        "5": HttpMethod.DELETE, "6": HttpMethod.HEAD,
        "7": HttpMethod.OPTIONS,
    }
    cfg.method = method_map.get(m, HttpMethod.GET)

    # Body for POST/PUT/PATCH
    if cfg.method in (HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH):
        print()
        print("  Kiểu nội dung request (body):")
        print("    1 = Form data (dạng key=value)")
        print("    2 = JSON")
        print("    3 = Văn bản thô (raw text)")
        print("    4 = Không có nội dung")
        bt = ask_str("Chọn (1-4)", "1")

        if bt == "1":
            print("  Nhập các trường form dạng key=value (dòng trống = xong):")
            form = {}
            while True:
                try:
                    line = input("    > ").strip()
                except (EOFError, KeyboardInterrupt):
                    break
                if not line:
                    break
                if "=" in line:
                    k, v = line.split("=", 1)
                    form[k.strip()] = v.strip()
                else:
                    print("    (đúng định dạng: key=value)")
            if form:
                cfg.form_data = form

        elif bt == "2":
            print("  Nhập JSON (gõ END khi xong):")
            json_lines = []
            while True:
                try:
                    line = input("    > ")
                except (EOFError, KeyboardInterrupt):
                    break
                if line.strip().upper() == "END":
                    break
                json_lines.append(line)
            try:
                cfg.json_data = json.loads("\n".join(json_lines))
                cfg.headers["Content-Type"] = "application/json"
            except json.JSONDecodeError:
                print("  ⚠ JSON không hợp lệ. Sẽ dùng nội dung rỗng.")

        elif bt == "3":
            cfg.raw_body = ask_str("Nội dung thô", "")
            cfg.content_type = ask_str("Content-Type", "text/plain")

    # Load pattern
    print()
    print("  Mẫu tải (số worker thay đổi thế nào theo thời gian):")
    print("    1 = CONSTANT  - cố định N worker")
    print("    2 = RAMP-UP   - tăng dần từ 1 -> N")
    print("    3 = STEP      - tăng theo từng bậc rời rạc")
    print("    4 = SPIKE     - bình thường rồi tăng vọt đột ngột")
    print("    5 = WAVE      - dao động hình sin")
    print("    6 = BURST     - bùng nổ theo chu kỳ")
    p = ask_str("Chọn (1-6)", "1")
    pattern_map = {
        "1": LoadPattern.CONSTANT, "2": LoadPattern.RAMP_UP,
        "3": LoadPattern.STEP, "4": LoadPattern.SPIKE,
        "5": LoadPattern.WAVE, "6": LoadPattern.BURST,
    }
    cfg.pattern = pattern_map.get(p, LoadPattern.CONSTANT)

    # Common parameters
    print()
    cfg.workers = ask_int("Số worker đồng thời tối đa", cfg.workers)
    cfg.duration_seconds = ask_int("Thời lượng test (giây)", cfg.duration_seconds)
    cfg.timeout = ask_int("Timeout mỗi request (giây)", cfg.timeout)

    # Pattern-specific parameters
    if cfg.pattern == LoadPattern.RAMP_UP:
        cfg.ramp_seconds = ask_int("Thời gian ramp-up (giây)", cfg.ramp_seconds)

    elif cfg.pattern == LoadPattern.STEP:
        print("  Nhập từng bước: <worker> <giây> (dòng trống = xong)")
        print("  Ví dụ: 5 20  (5 worker trong 20 giây)")
        steps = []
        while True:
            try:
                line = input("    > ").strip()
            except (EOFError, KeyboardInterrupt):
                break
            if not line:
                break
            parts = line.split()
            if len(parts) == 2:
                try:
                    steps.append(StepConfig(int(parts[0]), int(parts[1])))
                except ValueError:
                    print("    Không hợp lệ. Định dạng: <worker> <giây>")
            else:
                print("    Không hợp lệ. Định dạng: <worker> <giây>")
        if steps:
            cfg.steps = steps

    elif cfg.pattern == LoadPattern.SPIKE:
        cfg.spike_normal = ask_int("Số worker bình thường", cfg.spike_normal)
        cfg.spike_peak = ask_int("Số worker lúc tăng vọt (peak)", cfg.spike_peak)
        cfg.spike_at_second = ask_int("Tăng vọt bắt đầu ở giây thứ", cfg.spike_at_second)
        cfg.spike_duration = ask_int("Thời lượng tăng vọt (giây)", cfg.spike_duration)

    elif cfg.pattern == LoadPattern.WAVE:
        cfg.wave_min = ask_int("Số worker thấp nhất (wave)", cfg.wave_min)
        cfg.wave_max = ask_int("Số worker cao nhất (wave)", cfg.wave_max)
        cfg.wave_period = ask_int("Chu kỳ wave (giây)", cfg.wave_period)

    elif cfg.pattern == LoadPattern.BURST:
        cfg.burst_size = ask_int("Số worker mỗi đợt burst", cfg.burst_size)
        cfg.burst_interval = ask_int("Khoảng cách giữa các đợt burst (giây)", cfg.burst_interval)
        cfg.burst_duration = ask_int("Thời lượng mỗi đợt burst (giây)", cfg.burst_duration)

    # Rate limiting
    print()
    cfg.rate_limit_rps = ask_float(
        "Giới hạn tốc độ (req/s, 0=không giới hạn)", cfg.rate_limit_rps)

    # Think time
    cfg.think_time_min = ask_float("Think time tối thiểu (giây, 0=tắt)", 0.0)
    if cfg.think_time_min > 0:
        cfg.think_time_max = ask_float("Think time tối đa (giây)", cfg.think_time_min * 2)

    # Retry
    cfg.retry.max_retries = ask_int("Số lần thử lại tối đa mỗi request", 2)

    # Advanced features
    print()
    print("  ── TÍNH NĂNG NÂNG CAO ──")
    cfg.warmup_seconds = ask_int("Khởi động (warmup, giây, 0=bỏ qua)", 0)
    cfg.cooldown_seconds = ask_int("Hạ nhiệt (cooldown, giây, 0=bỏ qua)", 0)
    cfg.auto_throttle = ask_yesno("Bật tự động giảm tải (auto-throttle)?", False)
    cfg.circuit_breaker_enabled = ask_yesno("Bật circuit breaker?", False)

    # Diagnostics
    print()
    cfg.run_dns_check = ask_yesno("Kiểm tra DNS trước khi test?", True)
    cfg.run_ssl_check = ask_yesno("Kiểm tra SSL trước khi test?", True)

    # SSL verification
    cfg.verify_ssl = ask_yesno("Xác thực chứng chỉ SSL?", True)

    return cfg


def confirm_and_show(cfg: TestConfig) -> bool:
    """Show summary and ask for confirmation."""
    errors = cfg.validate()
    if errors:
        print("\n  ✗ CẤU HÌNH BỊ LỖI:")
        for e in errors:
            print(f"    - {e}")
        return False

    dur = LoadScheduler(cfg).get_total_duration()
    print()
    print("  ┌──────────────────────────────────────────┐")
    print("  │            TÓM TẮT TEST                  │")
    print("  └──────────────────────────────────────────┘")
    print(f"  URL:            {cfg.url}")
    print(f"  Phương thức:    {cfg.method.value}")
    print(f"  Mẫu tải:        {cfg.pattern.name}")
    print(f"  Số worker:      {cfg.workers}")
    print(f"  Thời lượng:     {int(dur)}s")
    print(f"  Timeout:        {cfg.timeout}s")
    rl = "Không giới hạn" if cfg.rate_limit_rps == 0 else f"{cfg.rate_limit_rps} req/s"
    print(f"  Giới hạn tốc độ: {rl}")
    print(f"  Thử lại:        {cfg.retry.max_retries}")
    print(f"  Warmup:         {cfg.warmup_seconds}s")
    print(f"  Cooldown:       {cfg.cooldown_seconds}s")
    print(f"  Auto-throttle:  {'BẬT' if cfg.auto_throttle else 'TẮT'}")
    print(f"  Circuit breaker:{'BẬT' if cfg.circuit_breaker_enabled else 'TẮT'}")
    print(f"  Xác thực SSL:   {cfg.verify_ssl}")
    print(f"  Theo redirect:  {cfg.follow_redirects}")
    print("  ──────────────────────────────────────────────")
    print()

    ans = ask_str("BẮT ĐẦU TEST? (y/n)", "y")
    return ans.lower() in ("y", "yes", "1")

# ═══════════════════════════════════════════════════════════════
#  SECTION 17: ORCHESTRATOR
#  Ties everything together: preflight, warmup, test, cooldown, report
# ═══════════════════════════════════════════════════════════════

class LoadTestOrchestrator:
    """
    Main orchestrator that manages the entire test lifecycle:
    1. Pre-flight diagnostics
    2. Warmup phase (optional)
    3. Main load test with TUI
    4. Cooldown phase (optional)
    5. Final report generation
    """

    def __init__(self, config: TestConfig):
        self.config = config
        self.stats = StatsCollector()
        self.rate_limiter = TokenBucketRateLimiter(config.rate_limit_rps)
        self.circuit_breaker = (
            CircuitBreaker(
                fail_threshold=config.cb_fail_threshold,
                reset_timeout=config.cb_reset_timeout,
            )
            if config.circuit_breaker_enabled
            else None
        )
        self.worker_engine = WorkerEngine(
            config, self.stats, self.rate_limiter, self.circuit_breaker
        )
        self.dashboard = NeonDashboard(
            config, self.stats, self.worker_engine, self.circuit_breaker
        )
        self.reporter = ReportGenerator(config, self.stats)

        # Alerting (push) + Status API (pull) - both best-effort, never
        # allowed to interrupt the test itself.
        self.alert_mgr = AlertManager(config)
        self.status_api = StatusAPI(
            config, self.stats, lambda: self.stats.get_connection_health().name
        )
        self._alert_stop_event = threading.Event()
        self._alert_thread: Optional[threading.Thread] = None

    def _start_background_services(self) -> None:
        """Start the Status API and the alert-check loop, if configured."""
        self.status_api.start()
        if self.alert_mgr.enabled:
            self._alert_thread = threading.Thread(
                target=self._alert_loop, daemon=True
            )
            self._alert_thread.start()

    def _alert_loop(self) -> None:
        """Background thread: re-evaluate health once a second."""
        while not self._alert_stop_event.is_set():
            try:
                self.alert_mgr.check(self.stats, self.circuit_breaker, self.config.url)
            except Exception:
                pass
            self._alert_stop_event.wait(1.0)

    def _stop_background_services(self) -> None:
        """Stop Status API + alert loop, and send the summary alert if asked."""
        self._alert_stop_event.set()
        if self._alert_thread:
            self._alert_thread.join(timeout=3)
        self.status_api.stop()
        if self.config.alert_on_complete:
            self.alert_mgr.send_summary(self.stats, self.config.url)

    def run_with_tui(self) -> None:
        """Run the full test with TUI dashboard."""
        self._start_background_services()

        # ── Phase 1: Pre-flight diagnostics ──
        if (self.config.run_dns_check or self.config.run_ssl_check
                or self.config.run_connectivity_check):
            self.stats.set_phase(TestPhase.PREFLIGHT)
            preflight_results = run_preflight_checks(self.config)
            for line in preflight_results:
                print(line)
                self.dashboard.add_log(line.strip())

            # Check if connectivity failed completely
            status_code, _, info = check_connectivity(
                self.config.url, self.config.timeout, self.config.verify_ssl
            )
            if status_code == 0 and "error" in info:
                print()
                print("  ⚠ CẢNH BÁO: Không kết nối được tới mục tiêu.")
                print("  Test vẫn sẽ chạy nhưng có thể gặp nhiều lỗi.")
                print()
                ans = ask_str("Vẫn tiếp tục? (y/n)", "y")
                if ans.lower() not in ("y", "yes", "1"):
                    print("  Đã hủy test.")
                    return

        # ── Phase 2: Warmup ──
        if self.config.warmup_seconds > 0:
            self.stats.set_phase(TestPhase.WARMUP)
            warmup_workers = self.config.warmup_workers
            print(f"\n  KHỞI ĐỘNG (WARMUP): {self.config.warmup_seconds}s "
                  f"({warmup_workers} worker)")
            self.dashboard.add_log(
                f"Warmup: {self.config.warmup_seconds}s"
            )

            # Temporarily reduce workers for warmup
            original_workers = self.config.workers
            self.config.workers = warmup_workers
            self.worker_engine.start()

            # Show warmup progress
            warmup_start = time.monotonic()
            try:
                while time.monotonic() - warmup_start < self.config.warmup_seconds:
                    time.sleep(1)
                    remaining = int(
                        self.config.warmup_seconds -
                        (time.monotonic() - warmup_start)
                    )
                    t = self.stats.snapshot_totals()
                    print(f"    Đang khởi động... còn {remaining}s  "
                          f"(Req: {t['total']})")
            except KeyboardInterrupt:
                pass

            self.worker_engine.stop()
            self.worker_engine.cleanup()
            self.config.workers = original_workers

            # Reset stats after warmup
            self.stats = StatsCollector()
            self.worker_engine = WorkerEngine(
                self.config, self.stats, self.rate_limiter,
                self.circuit_breaker
            )
            self.dashboard.stats = self.stats
            self.dashboard.worker_engine = self.worker_engine
            self.reporter = ReportGenerator(self.config, self.stats)

            print("  Khởi động xong. Bắt đầu test chính...\n")
            self.dashboard.add_log("Khởi động xong (warmup complete)")

        # ── Phase 3: Main test ──
        self.stats.set_phase(TestPhase.RUNNING)
        self.dashboard.add_log("═══ BẮT ĐẦU TEST ═══")
        self.dashboard.add_log(f"Mục tiêu: {self.config.url}")
        self.dashboard.add_log(
            f"Mẫu tải: {self.config.pattern.name}  "
            f"Worker: {self.config.workers}"
        )

        self.worker_engine.start()

        if curses is None:
            print("  ncurses chưa được cài — chuyển sang chế độ console đơn giản...")
            self._fallback_headless()
            self.dashboard.stop()
            self.worker_engine.cleanup()
            self.stats.set_phase(TestPhase.DONE)
            self._stop_background_services()
            self.reporter.print_console_report()
            self._save_reports()
            return
        try:
            curses.wrapper(self.dashboard.run)
        except KeyboardInterrupt:
            self.worker_engine.stop()
            print("\n  Đã dừng bởi người dùng (Ctrl+C)")
        except curses.error as e:
            print(f"\n  Lỗi giao diện TUI: {e}")
            print("  Chuyển sang chế độ hiển thị console đơn giản...")
            self._fallback_headless()
        except Exception as e:
            print(f"\n  Lỗi TUI không mong muốn: {e}")
            self.worker_engine.stop()
            self._fallback_headless()

        self.dashboard.stop()
        self.worker_engine.cleanup()

        # ── Phase 4: Cooldown ──
        if self.config.cooldown_seconds > 0:
            self.stats.set_phase(TestPhase.COOLDOWN)
            print(f"\n  HẠ NHIỆT (COOLDOWN): {self.config.cooldown_seconds}s...")
            try:
                time.sleep(self.config.cooldown_seconds)
            except KeyboardInterrupt:
                pass
            print("  Hạ nhiệt xong.")

        # ── Phase 5: Report ──
        self.stats.set_phase(TestPhase.DONE)
        self._stop_background_services()
        self.reporter.print_console_report()
        self._save_reports()

    def _fallback_headless(self) -> None:
        """Fallback if curses TUI fails: simple console output."""
        total_dur = LoadScheduler(self.config).get_total_duration()
        start = time.monotonic()
        try:
            while (time.monotonic() - start < total_dur
                   and not self.worker_engine.is_stopped()):
                time.sleep(1)
                t = self.stats.snapshot_totals()
                lat = self.stats.snapshot_latency()
                elapsed = int(time.monotonic() - start)
                thr = " [ĐANG GIẢM TẢI]" if self.stats.is_throttled else ""
                print(
                    f"  [{elapsed:3d}s] "
                    f"Req:{t['total']:6d}  "
                    f"OK:{t['success']:6d}  "
                    f"Lỗi:{t['fail']:5d}  "
                    f"RPS:{t['rps']:7.1f}  "
                    f"TB:{lat['avg']:6.0f}ms  "
                    f"P95:{lat['p95']:6.0f}ms"
                    f"{thr}"
                )
        except KeyboardInterrupt:
            self.worker_engine.stop()

    def run_headless(self) -> None:
        """Run without TUI (for CI/CD, scripts, or broken terminal)."""
        self._start_background_services()

        # Pre-flight
        if (self.config.run_dns_check or self.config.run_ssl_check
                or self.config.run_connectivity_check):
            preflight_results = run_preflight_checks(self.config)
            for line in preflight_results:
                print(line)

        # Warmup
        if self.config.warmup_seconds > 0:
            print(f"\n  KHỞI ĐỘNG (WARMUP): {self.config.warmup_seconds}s")
            original_workers = self.config.workers
            self.config.workers = self.config.warmup_workers
            self.worker_engine.start()
            time.sleep(self.config.warmup_seconds)
            self.worker_engine.stop()
            self.worker_engine.cleanup()
            self.config.workers = original_workers
            self.stats = StatsCollector()
            self.worker_engine = WorkerEngine(
                self.config, self.stats, self.rate_limiter,
                self.circuit_breaker
            )
            self.reporter = ReportGenerator(self.config, self.stats)
            print("  Khởi động xong.\n")

        # Main test
        total_dur = LoadScheduler(self.config).get_total_duration()
        print(f"  TEST CHẾ ĐỘ HEADLESS ({int(total_dur)}s)")
        print(f"  {'─' * 55}")

        self.worker_engine.start()
        start = time.monotonic()

        try:
            while time.monotonic() - start < total_dur:
                time.sleep(1)
                if self.worker_engine.is_stopped():
                    break
                t = self.stats.snapshot_totals()
                lat = self.stats.snapshot_latency()
                elapsed = int(time.monotonic() - start)
                thr = " [ĐANG GIẢM TẢI]" if self.stats.is_throttled else ""
                cb_str = ""
                if self.circuit_breaker:
                    cb_str = f" CB:{self.circuit_breaker.state.name}"
                print(
                    f"  [{elapsed:3d}s] "
                    f"Req:{t['total']:6d}  "
                    f"OK:{t['success']:6d}  "
                    f"Lỗi:{t['fail']:5d}  "
                    f"RPS:{t['rps']:7.1f}  "
                    f"TB:{lat['avg']:6.0f}ms  "
                    f"P95:{lat['p95']:6.0f}ms"
                    f"{thr}{cb_str}"
                )
        except KeyboardInterrupt:
            print("\n  Đang dừng...")
            self.worker_engine.stop()

        self.worker_engine.cleanup()

        # Cooldown
        if self.config.cooldown_seconds > 0:
            print(f"\n  HẠ NHIỆT (COOLDOWN): {self.config.cooldown_seconds}s...")
            time.sleep(self.config.cooldown_seconds)

        # Report
        self._stop_background_services()
        self.reporter.print_console_report()
        self._save_reports()

    def _save_reports(self) -> None:
        """Save report files based on config."""
        print()
        if self.config.save_json:
            try:
                path = self.reporter.save_json_report()
                print(f"  📄 Đã lưu JSON: {path}")
            except Exception as e:
                print(f"  ⚠ Lưu JSON thất bại: {e}")

        if self.config.save_csv:
            try:
                path = self.reporter.save_csv_report()
                print(f"  📊 Đã lưu CSV:  {path}")
            except Exception as e:
                print(f"  ⚠ Lưu CSV thất bại: {e}")

        if self.config.save_html:
            try:
                path = self.reporter.save_html_report()
                print(f"  🌐 Đã lưu HTML: {path}")
            except Exception as e:
                print(f"  ⚠ Lưu HTML thất bại: {e}")

        print()


# ═══════════════════════════════════════════════════════════════
#  SECTION 17B: MONITOR MODE (standalone heartbeat watch)
#  NOT a load test: sends ONE request at a time, at a fixed interval,
#  to catch lag or an outage from ANY cause - including a DDoS that
#  isn't coming from this tool. Pairs with AlertManager / StatusAPI.
# ═══════════════════════════════════════════════════════════════

def run_monitor_mode(config: "TestConfig", alert_mgr: "AlertManager",
                      duration_seconds: int, interval: float,
                      status_api: Optional["StatusAPI"] = None) -> None:
    """Lightweight heartbeat monitor for an already-deployed site.
    Watches for lag / outage and fires webhook alerts on state changes.
    Ctrl+C or --monitor-duration stops it. duration_seconds<=0 means
    run until interrupted."""
    print(f"\n  👁  CHẾ ĐỘ GIÁM SÁT (không tạo tải) — kiểm tra mỗi {interval:g}s")
    print(f"  Mục tiêu: {config.url}")
    if alert_mgr.enabled:
        print(f"  Cảnh báo tới: {alert_mgr.url}")
    print("  Nhấn Ctrl+C để dừng.\n")

    if status_api is not None:
        status_api.start()

    if requests is None:
        print(f"  ✗ Thiếu thư viện requests/urllib3: {_REQUESTS_IMPORT_ERROR}")
        print("  Cách khắc phục: pip install requests urllib3")
        return
    session = requests.Session()
    headers = dict(config.headers) if config.headers else dict(BROWSER_HEADERS)
    state = "ok"
    consecutive_fail = 0
    t_start = time.time()
    try:
        while duration_seconds <= 0 or (time.time() - t_start) < duration_seconds:
            t0 = time.perf_counter()
            ok, status_code, err = True, 0, ""
            try:
                r = session.get(
                    config.url, headers=headers, timeout=config.timeout,
                    verify=config.verify_ssl, allow_redirects=config.follow_redirects,
                )
                status_code = r.status_code
                ok = r.status_code < 500
            except Exception as e:
                ok = False
                err = str(e)[:100]
            elapsed_ms = (time.perf_counter() - t0) * 1000

            consecutive_fail = 0 if ok else consecutive_fail + 1

            if consecutive_fail >= 3:
                new_state = "down"
            elif not ok or (config.alert_latency_ms > 0
                             and elapsed_ms >= config.alert_latency_ms):
                new_state = "lagging"
            else:
                new_state = "ok"

            ts_str = datetime.now().strftime("%H:%M:%S")
            icon = {"ok": "✓", "lagging": "⚠", "down": "✗"}[new_state]
            extra = f"  {err}" if err else ""
            print(f"  [{ts_str}] {icon} {elapsed_ms:7.0f}ms  HTTP {status_code or '-'}{extra}")

            if new_state != state:
                msgs = {
                    "down": (f"🔴 {config.url} KHÔNG PHẢN HỒI "
                             f"({consecutive_fail} lần liên tiếp). "
                             f"Có thể đang bị DDoS hoặc server đã sập."),
                    "lagging": f"🟠 {config.url} đang LAG — {elapsed_ms:.0f}ms cho 1 request.",
                    "ok": f"✅ {config.url} đã ỔN ĐỊNH trở lại.",
                }
                alert_mgr.send(f"monitor:{new_state}", msgs[new_state], force=True)
                state = new_state

            time.sleep(max(0.5, interval))
    except KeyboardInterrupt:
        print("\n  Đã dừng giám sát.\n")
    finally:
        if status_api is not None:
            status_api.stop()


# ═══════════════════════════════════════════════════════════════
#  SECTION 18: CLI ARGUMENT PARSER
#  Full command-line interface with all options.
# ═══════════════════════════════════════════════════════════════

def build_arg_parser() -> argparse.ArgumentParser:
    """Build the argument parser with all supported options."""
    parser = argparse.ArgumentParser(
        prog="lt_ultra",
        description=(
            f"{APP_NAME} v{APP_VERSION} [{APP_CODENAME}]\n"
            f"{APP_TAGLINE}"
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
VÍ DỤ:
  # Chế độ tương tác (hỏi từng bước)
  python lt_ultra.py

  # Test GET nhanh
  python lt_ultra.py -u https://example.com -w 10 -d 60

  # POST kèm form data
  python lt_ultra.py -u URL -X POST --form name=Bot --form email=a@b.com

  # Ramp-up kèm kiểm tra DNS/SSL
  python lt_ultra.py -u URL --pattern ramp --ramp 15 -w 30 -d 90

  # Mẫu wave, chạy headless (không TUI)
  python lt_ultra.py -u URL --pattern wave -w 20 -d 120 --headless

  # Kèm giới hạn tốc độ và circuit breaker
  python lt_ultra.py -u URL -w 20 -d 60 --rate-limit 50 --circuit-breaker

  # Bỏ qua xác thực SSL (cho chứng chỉ tự ký)
  python lt_ultra.py -u https://192.168.1.1:8443 --no-verify-ssl

  # Nạp cấu hình từ file
  python lt_ultra.py --config my_test.json

  # Test kèm cảnh báo webhook khi web lag/lỗi nhiều (vd. báo qua vuzbot)
  python lt_ultra.py -u URL -w 20 -d 60 \\
      --alert-webhook http://127.0.0.1:8790/notify --alert-secret s3cret \\
      --alert-latency-ms 2000 --alert-error-rate 30 --alert-on-complete

  # Kiểm tra nhanh webhook cảnh báo có hoạt động không (không chạy test)
  python lt_ultra.py --alert-webhook URL --alert-secret s3cret \\
      --send-test-alert "Test cảnh báo từ lt_ultra"

  # Chế độ GIÁM SÁT liên tục (không tạo tải) để bắt lag/DDoS bất cứ lúc nào
  python lt_ultra.py -u URL --monitor --monitor-interval 10 \\
      --alert-webhook http://127.0.0.1:8790/notify --alert-secret s3cret \\
      --alert-latency-ms 1500
""",
    )

    # Target
    parser.add_argument(
        "--url", "-u", type=str, default=None,
        help="URL mục tiêu cần test"
    )
    parser.add_argument(
        "--method", "-X", type=str, default="GET",
        choices=["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"],
        help="Phương thức HTTP (mặc định: GET)"
    )

    # Timing
    parser.add_argument(
        "--duration", "-d", type=int, default=DEFAULT_DURATION,
        help=f"Thời lượng test tính bằng giây (mặc định: {DEFAULT_DURATION})"
    )
    parser.add_argument(
        "--workers", "-w", type=int, default=DEFAULT_WORKERS,
        help=f"Số worker đồng thời (mặc định: {DEFAULT_WORKERS})"
    )
    parser.add_argument(
        "--timeout", type=int, default=DEFAULT_TIMEOUT,
        help=f"Timeout mỗi request tính bằng giây (mặc định: {DEFAULT_TIMEOUT})"
    )

    # Load pattern
    parser.add_argument(
        "--pattern", type=str, default="constant",
        choices=["constant", "ramp", "step", "spike", "wave", "burst"],
        help="Mẫu tải (mặc định: constant)"
    )
    parser.add_argument(
        "--ramp", type=int, default=10,
        help="Thời gian ramp-up tính bằng giây"
    )

    # Rate limiting
    parser.add_argument(
        "--rate-limit", type=float, default=0,
        help="Số request tối đa mỗi giây (0=không giới hạn)"
    )

    # Body data
    parser.add_argument(
        "--form", type=str, action="append",
        help="Trường form dạng key=value (có thể lặp lại)"
    )
    parser.add_argument(
        "--json-body", type=str,
        help="Chuỗi JSON làm nội dung request"
    )
    parser.add_argument(
        "--raw-body", type=str,
        help="Nội dung request dạng văn bản thô"
    )
    parser.add_argument(
        "--content-type", type=str,
        default="application/x-www-form-urlencoded",
        help="Header Content-Type"
    )

    # Headers
    parser.add_argument(
        "--header", type=str, action="append",
        help="Header tùy chỉnh Key:Value (có thể lặp lại)"
    )
    parser.add_argument(
        "--browser-headers", action="store_true", default=True,
        help="Dùng header giống trình duyệt thật (mặc định: True)"
    )

    # Retry
    parser.add_argument(
        "--retries", type=int, default=2,
        help="Số lần thử lại tối đa mỗi request (mặc định: 2)"
    )

    # SSL / Redirects
    parser.add_argument(
        "--no-verify-ssl", action="store_true",
        help="Tắt xác thực chứng chỉ SSL"
    )
    parser.add_argument(
        "--no-follow-redirects", action="store_true",
        help="Không tự động theo redirect"
    )

    # Advanced
    parser.add_argument(
        "--warmup", type=int, default=0,
        help="Thời lượng khởi động (warmup) tính bằng giây"
    )
    parser.add_argument(
        "--cooldown", type=int, default=0,
        help="Thời lượng hạ nhiệt (cooldown) tính bằng giây"
    )
    parser.add_argument(
        "--auto-throttle", action="store_true",
        help="Bật tự động giảm tải khi tỉ lệ lỗi cao"
    )
    parser.add_argument(
        "--circuit-breaker", action="store_true",
        help="Bật circuit breaker"
    )
    parser.add_argument(
        "--think-time", type=str,
        help="Khoảng think time: min,max (giây)"
    )

    # Diagnostics
    parser.add_argument(
        "--skip-dns", action="store_true",
        help="Bỏ qua kiểm tra DNS trước khi test"
    )
    parser.add_argument(
        "--skip-ssl", action="store_true",
        help="Bỏ qua kiểm tra SSL trước khi test"
    )

    # Output
    parser.add_argument(
        "--headless", action="store_true",
        help="Chạy không TUI (chỉ in ra console)"
    )
    parser.add_argument(
        "--config", type=str,
        help="Nạp cấu hình từ file JSON"
    )
    parser.add_argument(
        "--output-dir", type=str, default="./lt_ultra_results",
        help="Thư mục lưu báo cáo kết quả"
    )
    parser.add_argument(
        "--save-html", action="store_true",
        help="Lưu thêm báo cáo dạng HTML"
    )
    parser.add_argument(
        "--verbose", action="store_true",
        help="Ghi log chi tiết"
    )
    parser.add_argument(
        "--json", action="store_true",
        help="Xuất thông tin dạng JSON (dùng cho app Vz Tool / tự động hóa)"
    )
    parser.add_argument(
        "--version", action="store_true",
        help="In phiên bản và thoát"
    )

    # Alerting (webhook push) - notifies you when the target lags,
    # errors heavily, or the circuit breaker trips.
    parser.add_argument(
        "--alert-webhook", type=str, default="",
        help="URL webhook nhận cảnh báo khi web lag/lỗi nhiều "
             "(tương thích endpoint /notify của vuzbot.py)"
    )
    parser.add_argument(
        "--alert-secret", type=str, default="",
        help="Khóa HMAC cho webhook cảnh báo (hỗ trợ @env:TEN_BIEN)"
    )
    parser.add_argument(
        "--alert-latency-ms", type=float, default=0.0,
        help="Cảnh báo khi độ trễ P95 vượt mức này (ms), 0=tắt"
    )
    parser.add_argument(
        "--alert-error-rate", type=float, default=50.0,
        help="Cảnh báo khi tỉ lệ lỗi vượt mức này (%%, mặc định 50)"
    )
    parser.add_argument(
        "--alert-cooldown", type=int, default=60,
        help="Giãn cách tối thiểu giữa các lần đổi trạng thái cảnh báo (giây)"
    )
    parser.add_argument(
        "--alert-on-complete", action="store_true",
        help="Gửi thêm 1 cảnh báo tóm tắt khi test kết thúc"
    )
    parser.add_argument(
        "--send-test-alert", type=str, default="",
        help="Chỉ gửi 1 tin nhắn thử tới --alert-webhook rồi thoát "
             "(để kiểm tra cấu hình, không chạy test)"
    )

    # Status API (pull) - cho công cụ khác (vd. bot Telegram/Zalo) theo dõi
    parser.add_argument(
        "--status-api", action="store_true",
        help="Bật Status API (GET /status) để công cụ khác theo dõi trực tiếp"
    )
    parser.add_argument(
        "--status-api-host", type=str, default="127.0.0.1",
        help="Địa chỉ lắng nghe Status API (mặc định: 127.0.0.1, chỉ máy này)"
    )
    parser.add_argument(
        "--status-api-port", type=int, default=8795,
        help="Cổng cho Status API (mặc định: 8795)"
    )
    parser.add_argument(
        "--status-api-token", type=str, default="",
        help="Bearer token bảo vệ Status API (hỗ trợ @env:TEN_BIEN)"
    )

    # Monitor mode: chỉ theo dõi (không tạo tải), để bắt lag/DDoS bất cứ lúc nào
    parser.add_argument(
        "--monitor", action="store_true",
        help="Chạy chế độ GIÁM SÁT (không tạo tải): gửi 1 request/khoảng thời "
             "gian để phát hiện lag/outage và gửi cảnh báo, cần kèm -u"
    )
    parser.add_argument(
        "--monitor-interval", type=float, default=5.0,
        help="Khoảng cách giữa 2 lần kiểm tra ở chế độ giám sát (giây, mặc định 5)"
    )
    parser.add_argument(
        "--monitor-duration", type=int, default=0,
        help="Thời lượng giám sát (giây, 0=chạy tới khi Ctrl+C)"
    )

    return parser


def config_from_args(args) -> TestConfig:
    """Build TestConfig from parsed CLI arguments."""

    # Load from config file if specified
    if args.config:
        try:
            with open(args.config, "r", encoding="utf-8") as f:
                data = json.load(f)
            return TestConfig.from_dict(data)
        except FileNotFoundError:
            print(f"  LỖI: Không tìm thấy file cấu hình: {args.config}")
            sys.exit(1)
        except json.JSONDecodeError as e:
            print(f"  LỖI: JSON trong file cấu hình không hợp lệ: {e}")
            sys.exit(1)
        except Exception as e:
            print(f"  LỖI: {e}")
            sys.exit(1)

    cfg = TestConfig()

    # Target
    if args.url:
        cfg.url = args.url
    cfg.method = HttpMethod(args.method.upper())
    cfg.duration_seconds = args.duration
    cfg.workers = args.workers
    cfg.timeout = args.timeout

    # Pattern
    pattern_map = {
        "constant": LoadPattern.CONSTANT,
        "ramp": LoadPattern.RAMP_UP,
        "step": LoadPattern.STEP,
        "spike": LoadPattern.SPIKE,
        "wave": LoadPattern.WAVE,
        "burst": LoadPattern.BURST,
    }
    cfg.pattern = pattern_map.get(args.pattern, LoadPattern.CONSTANT)
    if args.ramp:
        cfg.ramp_seconds = args.ramp

    # Rate limit
    cfg.rate_limit_rps = args.rate_limit

    # Body
    if args.form:
        form = {}
        for item in args.form:
            if "=" in item:
                k, v = item.split("=", 1)
                form[k.strip()] = v.strip()
        cfg.form_data = form
        cfg.method = HttpMethod.POST  # Auto-switch to POST if form given

    if args.json_body:
        try:
            cfg.json_data = json.loads(args.json_body)
            cfg.headers["Content-Type"] = "application/json"
        except json.JSONDecodeError:
            print("  CẢNH BÁO: --json-body không hợp lệ, sẽ bỏ qua.")

    if args.raw_body:
        cfg.raw_body = args.raw_body
        cfg.content_type = args.content_type

    # Headers
    if args.header:
        for item in args.header:
            if ":" in item:
                k, v = item.split(":", 1)
                cfg.headers[k.strip()] = v.strip()

    # Retry
    cfg.retry.max_retries = args.retries

    # SSL / Redirects
    if args.no_verify_ssl:
        cfg.verify_ssl = False
    if args.no_follow_redirects:
        cfg.follow_redirects = False

    # Advanced
    cfg.warmup_seconds = args.warmup
    cfg.cooldown_seconds = args.cooldown
    cfg.auto_throttle = args.auto_throttle
    cfg.circuit_breaker_enabled = args.circuit_breaker

    # Think time
    if args.think_time:
        parts = args.think_time.split(",")
        if len(parts) == 2:
            try:
                cfg.think_time_min = float(parts[0])
                cfg.think_time_max = float(parts[1])
            except ValueError:
                print("  CẢNH BÁO: Định dạng --think-time không hợp lệ.")

    # Diagnostics
    if args.skip_dns:
        cfg.run_dns_check = False
    if args.skip_ssl:
        cfg.run_ssl_check = False

    # Output
    cfg.output_dir = args.output_dir
    cfg.save_html = args.save_html
    cfg.verbose_log = args.verbose

    # Alerting / Status API
    cfg.alert_webhook_url = args.alert_webhook
    cfg.alert_webhook_secret = args.alert_secret
    cfg.alert_latency_ms = args.alert_latency_ms
    cfg.alert_error_rate_pct = args.alert_error_rate
    cfg.alert_cooldown_seconds = args.alert_cooldown
    cfg.alert_on_complete = args.alert_on_complete
    cfg.status_api_enabled = args.status_api
    cfg.status_api_host = args.status_api_host
    cfg.status_api_port = args.status_api_port
    cfg.status_api_token = args.status_api_token

    return cfg

# ═══════════════════════════════════════════════════════════════
#  SECTION 19: SIGNAL HANDLER (graceful shutdown)
# ═══════════════════════════════════════════════════════════════

_shutdown_requested = False

def signal_handler(signum, frame):
    """Handle Ctrl+C gracefully."""
    global _shutdown_requested
    _shutdown_requested = True
    print("\n\n  ⏹ Đã nhận yêu cầu dừng. Đang dừng an toàn...")
    # Don't exit immediately, let threads clean up


# ═══════════════════════════════════════════════════════════════
#  SECTION 20: ENVIRONMENT CHECK
#  Verify Termux/Python environment before running.
# ═══════════════════════════════════════════════════════════════

def check_environment() -> List[str]:
    """Check environment and return warnings."""
    warnings = []

    # Python version
    py_ver = sys.version_info
    if py_ver < (3, 8):
        warnings.append(
            f"Python {py_ver.major}.{py_ver.minor} đã cũ. "
            f"Khuyến nghị dùng 3.8+. Chạy: pkg install python"
        )

    # Check if running on Termux
    is_termux = "com.termux" in os.environ.get("HOME", "")
    if is_termux:
        # Check if wake lock is held
        try:
            result = os.popen("termux-wake-lock 2>/dev/null").read()
        except Exception:
            pass
        warnings.append(
            "Mẹo: Chạy 'termux-wake-lock' trước khi test lâu "
            "để tránh Android tắt Termux giữa chừng."
        )

    # Check requests version
    try:
        req_ver = requests.__version__
        major = int(req_ver.split(".")[0])
        if major < 2:
            warnings.append(
                f"Thư viện requests {req_ver} đã cũ. "
                f"Chạy: pip install --upgrade requests"
            )
    except Exception:
        pass

    # Check terminal size
    try:
        cols, rows = os.get_terminal_size()
        if cols < 50 or rows < 16:
            warnings.append(
                f"Terminal hiện tại {cols}x{rows}. "
                f"TUI cần tối thiểu 50x16. "
                f"Hãy thử xoay ngang màn hình."
            )
    except (OSError, ValueError):
        pass  # Not a terminal (piped output)

    return warnings


# ═══════════════════════════════════════════════════════════════
#  SECTION 21: MAIN ENTRY POINT
# ═══════════════════════════════════════════════════════════════

def main():
    """Main entry point."""
    # Register signal handler
    signal.signal(signal.SIGINT, signal_handler)

    if "--version" in sys.argv[1:]:
        if "--json" in sys.argv[1:]:
            print(json.dumps({"ok": True, "tool": "lt_ultra", "version": APP_VERSION, "features": ["alert_webhook", "status_api", "monitor_mode"]}))
        else:
            print(f"{APP_NAME} {APP_VERSION}")
        sys.exit(0)

    # Print banner
    if "--json" not in sys.argv[1:]:
        print_banner()

    # Environment check
    env_warnings = check_environment()
    if env_warnings:
        print("  GHI CHÚ MÔI TRƯỜNG:")
        for w in env_warnings:
            print(f"    • {w}")
        print()

    # Parse arguments
    parser = build_arg_parser()
    args = parser.parse_args()

    # ── Quick utility: test the alert webhook without running a test ──
    if args.send_test_alert:
        tmp_cfg = TestConfig()
        tmp_cfg.alert_webhook_url = args.alert_webhook
        tmp_cfg.alert_webhook_secret = args.alert_secret
        tmp_cfg.alert_cooldown_seconds = 1
        mgr = AlertManager(tmp_cfg)
        if not mgr.enabled:
            print("  ✗ Cần có --alert-webhook để gửi cảnh báo thử.")
            sys.exit(1)
        ok = mgr.send("manual_test", args.send_test_alert, force=True)
        print("  ✓ Đã gửi cảnh báo thử." if ok else
              "  ✗ Gửi thất bại (kiểm tra lại URL/secret/kết nối mạng).")
        sys.exit(0 if ok else 1)

    # ── Monitor mode: chỉ theo dõi, không tạo tải ──
    if args.monitor:
        if not args.url:
            print("  ✗ Chế độ --monitor cần có --url (hoặc -u).")
            sys.exit(1)
        mon_cfg = config_from_args(args)
        mon_mgr = AlertManager(mon_cfg)
        mon_api = StatusAPI(
            mon_cfg, StatsCollector(), lambda: "MONITOR"
        ) if mon_cfg.status_api_enabled else None
        run_monitor_mode(
            mon_cfg, mon_mgr, args.monitor_duration, args.monitor_interval,
            status_api=mon_api,
        )
        sys.exit(0)

    # Determine mode
    has_cli_args = args.url is not None or args.config is not None
    headless = args.headless

    if has_cli_args:
        # ── CLI MODE ──
        config = config_from_args(args)

        # Validate
        errors = config.validate()
        if errors:
            print("  ✗ CẤU HÌNH BỊ LỖI:")
            for e in errors:
                print(f"    - {e}")
            print()
            print("  Hãy sửa các lỗi trên rồi thử lại.")
            print("  Chạy với --help để xem hướng dẫn sử dụng.")
            sys.exit(1)

        # Create orchestrator and run
        orchestrator = LoadTestOrchestrator(config)
        if headless:
            orchestrator.run_headless()
        else:
            orchestrator.run_with_tui()

    else:
        # ── INTERACTIVE MODE ──
        config = TestConfig()
        config = interactive_configure(config)

        if not confirm_and_show(config):
            print("\n  Đã hủy test.\n")
            sys.exit(0)

        orchestrator = LoadTestOrchestrator(config)
        orchestrator.run_with_tui()


# ═══════════════════════════════════════════════════════════════
#  ENTRY
# ═══════════════════════════════════════════════════════════════

if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\n\n  ⏹ Đã dừng bởi người dùng.\n")
        sys.exit(0)
    except BrokenPipeError:
        # Output was piped to head/less and closed
        sys.exit(0)
    except Exception as e:
        print(f"\n  ═══ LỖI NGHIÊM TRỌNG ═══")
        print(f"  {e}")
        print()
        traceback.print_exc()
        print()
        print("  Nếu lỗi này vẫn tiếp diễn, hãy thử:")
        print("    1. pip install --upgrade requests urllib3")
        print("    2. pkg install python ncurses")
        print("    3. Chạy kèm cờ --headless")
        print()
        sys.exit(1)