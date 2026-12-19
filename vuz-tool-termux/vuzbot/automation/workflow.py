"""Safe If-This-Then-That workflow engine with template variable interpolation."""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Callable, Dict, List, Optional

_VAR_RE = re.compile(r"\{\{\s*([a-zA-Z0-9_]+)\s*\}\}")


def render_template(template: str, ctx: Dict[str, Any]) -> str:
    """Substitute ``{{var}}`` placeholders safely without executing code."""
    return _VAR_RE.sub(lambda m: str(ctx.get(m.group(1), "")), str(template))


@dataclass
class WorkflowRule:
    """Declarative event -> condition -> actions rule."""

    name: str
    event: str
    contains: str = ""
    equals: Dict[str, str] = field(default_factory=dict)
    actions: List[Dict[str, str]] = field(default_factory=list)
    enabled: bool = True

    def matches(self, event: str, ctx: Dict[str, Any]) -> bool:
        if not self.enabled or self.event != event:
            return False
        if self.contains:
            hay = " ".join(str(v) for v in ctx.values()).lower()
            if self.contains.lower() not in hay:
                return False
        for k, expected in self.equals.items():
            if str(ctx.get(k, "")) != str(expected):
                return False
        return True


class WorkflowEngine:
    """Evaluates registered ``WorkflowRule`` items and dispatches allowlisted actions."""

    def __init__(self, action_handlers: Optional[Dict[str, Callable[[Dict[str, str]], Any]]] = None) -> None:
        self.rules: List[WorkflowRule] = []
        self.handlers: Dict[str, Callable[[Dict[str, str]], Any]] = dict(action_handlers or {})

    def register_action(self, action_type: str, fn: Callable[[Dict[str, str]], Any]) -> None:
        self.handlers[str(action_type)] = fn

    def add_rule(self, rule: WorkflowRule) -> None:
        self.rules = [r for r in self.rules if r.name != rule.name]
        self.rules.append(rule)

    def emit(self, event: str, ctx: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Trigger matching rules for ``event`` and return per-action outcomes."""
        results: List[Dict[str, Any]] = []
        for rule in self.rules:
            if not rule.matches(event, ctx):
                continue
            for act in rule.actions:
                act_type = str(act.get("type") or "")
                rendered = {k: render_template(v, ctx) for k, v in act.items() if k != "type"}
                handler = self.handlers.get(act_type)
                if handler is None:
                    results.append({"rule": rule.name, "action": act_type, "ok": False, "error": "unknown_action"})
                    continue
                try:
                    handler(rendered)
                    results.append({"rule": rule.name, "action": act_type, "ok": True})
                except Exception as exc:
                    results.append({"rule": rule.name, "action": act_type, "ok": False, "error": str(exc)[:160]})
        return results
