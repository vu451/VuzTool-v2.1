"""Multi-channel adapter suite for VuzBot v2."""
from __future__ import annotations

from .base import BotError, ChannelAdapter, split_text
from .discord import DiscordAdapter, verify_discord_signature
from .email_ch import EmailAdapter
from .matrix import MatrixAdapter
from .sms import SmsAdapter
from .telegram import TelegramAdapter
from .webchat import WEBCHAT_HTML, WebChatHandler
from .zalo import ZaloClient, verify_zalo_signature

__all__ = [
    "BotError",
    "ChannelAdapter",
    "DiscordAdapter",
    "EmailAdapter",
    "MatrixAdapter",
    "SmsAdapter",
    "TelegramAdapter",
    "WEBCHAT_HTML",
    "WebChatHandler",
    "ZaloClient",
    "split_text",
    "verify_discord_signature",
    "verify_zalo_signature",
]
