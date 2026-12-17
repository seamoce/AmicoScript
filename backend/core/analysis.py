"""LLM analysis job processing.

Long transcripts are the normal case here, not the exception: a one-hour
meeting is roughly 9k words ≈ 12k tokens, and local servers commonly run a
4k–8k context window. Sending the whole thing in one prompt means the model
silently drops the oldest part of the input, which produced confident
summaries covering only the *end* of the recording.

So anything that does not fit the configured budget is processed map-reduce
style: collect notes on each chunk, then write a summary from those notes.
Translation is the exception — its chunks are concatenated rather than
reduced, because merging translated passages would rewrite them.
"""
import json as _json
import re
import time
from dataclasses import dataclass
from json import JSONDecodeError

import requests as _req
import state
from db import new_session
from llm_providers import build_headers, chat_url, get_provider
from models import Analysis, Transcript
from sqlmodel import select

from core.job_helpers import append_job_log, handle_job_error, push_event

# Rough characters-per-token ratio for English prose. Real tokenizers vary by
# model, so this is deliberately conservative — over-estimating the token count
# costs an extra chunk boundary, under-estimating costs silent truncation.
_CHARS_PER_TOKEN = 3.6

# Tokens reserved inside the context window for the instruction text and the
# model's own reply, so the transcript never fills the whole budget.
_PROMPT_OVERHEAD_TOKENS = 400


def estimate_tokens(text: str) -> int:
    """Approximate the token count of *text* (over-estimates on purpose)."""
    if not text:
        return 0
    return int(len(text) / _CHARS_PER_TOKEN) + 1


def _split_paragraphs(text: str) -> list[str]:
    """Split on blank lines, then lines, then sentences — the natural seams."""
    parts = [p for p in re.split(r"\n\s*\n", text) if p.strip()]
    if len(parts) > 1:
        return parts
    parts = [p for p in text.splitlines() if p.strip()]
    if len(parts) > 1:
        return parts
    return [s for s in re.split(r"(?<=[.!?])\s+", text) if s.strip()]


def _hard_split(piece: str, max_chars: int) -> list[str]:
    """Last resort for a single unit longer than a whole chunk (no punctuation)."""
    return [piece[i:i + max_chars] for i in range(0, len(piece), max_chars)]


_LINE_RULES = (
    "Each line starts with a number in square brackets, like [12]. Translate every line "
    "separately and start each translated line with the same number. Never merge, split "
    "or skip lines. Output only the numbered translated lines, no explanations."
)

_NUMBERED_LINE = re.compile(r"^\s*\[(\d+)\]\s?(.*)$")


def numbered_lines(segments: list[dict]) -> str:
    """Transcript lines as "[index] text", one paragraph each so chunks split between lines."""
    return "\n\n".join(
        f"[{i}] {' '.join(str(seg.get('text', '')).split())}"
        for i, seg in enumerate(segments)
        if str(seg.get("text", "")).strip()
    )


_THINK_BLOCK = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)


def parse_numbered_lines(text: str) -> dict[int, str]:
    """Map line index to its translation.

    Small models sometimes leak their reasoning ("<think>…</think>", or a stray
    closing tag) or add a remark after the last line. Text after a closing tag
    is dropped, and unnumbered text only continues a line when no blank line
    separates them: a new paragraph without a number is commentary.
    """
    text = _THINK_BLOCK.sub("", text)
    result: dict[int, str] = {}
    current: int | None = None
    for raw in text.splitlines():
        cut = raw.lower().find("</think>")
        leaked = cut >= 0
        if leaked:
            raw = raw[:cut]
        match = _NUMBERED_LINE.match(raw)
        if match:
            current = int(match.group(1))
            result[current] = match.group(2).strip()
        elif current is not None and raw.strip():
            result[current] = f"{result[current]} {raw.strip()}".strip()
        elif not raw.strip():
            current = None
        if leaked:
            current = None
    return {k: v for k, v in result.items() if v}


def format_numbered_lines(lines: dict[int, str]) -> str:
    return "\n".join(f"[{i}] {lines[i]}" for i in sorted(lines))


def strip_line_numbers(text: str) -> str:
    """The translation as plain text, for reading and copying."""
    return "\n".join(_NUMBERED_LINE.sub(r"\2", line) for line in text.splitlines())


def chunk_text(text: str, max_tokens: int) -> list[str]:
    """Split *text* into pieces that each fit within *max_tokens*.

    Splits on paragraph, then line, then sentence boundaries so a chunk rarely
    cuts through the middle of a spoken sentence.
    """
    if max_tokens <= 0 or estimate_tokens(text) <= max_tokens:
        return [text] if text.strip() else []

    # -1 keeps the invariant estimate_tokens(chunk) <= max_tokens exact, rather
    # than one token over on a chunk that lands exactly on the boundary.
    max_chars = max(1, int(max_tokens * _CHARS_PER_TOKEN) - 1)
    chunks: list[str] = []
    current = ""

    for piece in _split_paragraphs(text):
        if len(piece) > max_chars:
            if current:
                chunks.append(current)
                current = ""
            chunks.extend(_hard_split(piece, max_chars))
            continue
        candidate = f"{current}\n\n{piece}" if current else piece
        if len(candidate) > max_chars:
            chunks.append(current)
            current = piece
        else:
            current = candidate

    if current.strip():
        chunks.append(current)
    return chunks


# ---------------------------------------------------------------------------
# Prompts
# ---------------------------------------------------------------------------


_SUMMARY_FIDELITY = (
    "Use only what is stated in the source. Keep topics separate even when they share "
    "people, dates, or similar names. Do not turn proposals into decisions, questions "
    "into facts, or a lack of commitment into a rejection. Keep dates and blockers "
    "attached to the right item. State who agreed to do what; approving work does not make "
    "someone its owner. Do not invent causal links or guess missing details. "
)
_SUMMARY_NOTES = (
    "Write compact bullet notes for a later summary, not a narrative. "
    "Label each point by topic and status (e.g. proposal, decision, commitment, or open question). "
    "Preserve changes and disagreements. For decisions and reversals, keep the specific "
    "wording (e.g. 'hold the launch') rather than broadening its meaning. "
    "Skip repetition and asides that do not affect the main topics."
)
_SUMMARY_FINAL = (
    "Write concise Markdown bullets on the main points and outcomes. Omit unrelated asides. "
    "If a later explicit decision replaces an earlier proposal or decision on the same item, "
    "give the latest stated status. A decision to wait is still a decision; distinguish it "
    "from the issue that is pending. Put stated follow-ups with their topic. "
    "Do not mention the summarization process."
)


def build_analysis_prompt(
    analysis_type: str,
    full_text: str,
    target_language: str = "",
    custom_prompt: str = "",
    output_language: str = "",
) -> str:
    """Build the LLM prompt string for an analysis type."""
    text_block = f"<transcript>\n{full_text}\n</transcript>"
    lang_suffix = f"\n\nPlease respond in {output_language}." if output_language.strip() else ""

    if analysis_type == "summary":
        return (
            "Summarize the audio transcript. " + _SUMMARY_FIDELITY + _SUMMARY_FINAL
            + "\n\n" + text_block
            + lang_suffix
        )
    if analysis_type == "action_items":
        return (
            "You are a helpful assistant. Extract all action items, tasks, and to-dos from "
            "the following audio transcript. Format them as a bulleted list. "
            "If there are no action items, say so explicitly.\n\n"
            + text_block
            + lang_suffix
        )
    if analysis_type == "translate":
        lang = target_language.strip() or "English"
        return (
            f"You are a professional translator. Translate the following audio transcript "
            f"into {lang}. Preserve the meaning and tone faithfully. "
            + _LINE_RULES
            + "\n\n"
            + text_block
            + f"\n\nWrite every line in {lang}, not in English unless {lang} is English."
        )
    if analysis_type == "custom":
        return f"{custom_prompt}\n\n{text_block}{lang_suffix}"

    raise ValueError(f"Unknown analysis_type: {analysis_type!r}")


def _build_map_prompt(
    analysis_type: str,
    chunk: str,
    index: int,
    total: int,
    target_language: str = "",
    custom_prompt: str = "",
    output_language: str = "",
) -> str:
    """Prompt for one chunk of a transcript that is too long to send at once."""
    text_block = f"<transcript_part>\n{chunk}\n</transcript_part>"
    lang_suffix = f"\n\nPlease respond in {output_language}." if output_language.strip() else ""
    position = f"This is part {index} of {total} of a longer recording."

    if analysis_type == "summary":
        return (
            position + " " + _SUMMARY_FIDELITY + _SUMMARY_NOTES
            + "\n\n" + text_block + lang_suffix
        )
    if analysis_type == "action_items":
        return (
            "You are a helpful assistant. " + position + " List every action item, task or "
            "to-do mentioned in this part as a bulleted list. Reply with an empty list if "
            "there are none.\n\n" + text_block + lang_suffix
        )
    if analysis_type == "translate":
        lang = target_language.strip() or "English"
        return (
            f"You are a professional translator. {position} Translate it into {lang}, "
            "preserving meaning and tone. " + _LINE_RULES + "\n\n" + text_block
            + f"\n\nWrite every line in {lang}, not in English unless {lang} is English."
        )
    if analysis_type == "custom":
        return f"{custom_prompt}\n\n{position}\n\n{text_block}{lang_suffix}"

    raise ValueError(f"Unknown analysis_type: {analysis_type!r}")


def _build_reduce_prompt(
    analysis_type: str,
    partials: list[str],
    custom_prompt: str = "",
    output_language: str = "",
    *,
    intermediate: bool = False,
) -> str:
    """Prompt that merges per-chunk outputs, producing notes for intermediate summaries."""
    joined = "\n\n".join(
        f"<part index=\"{i}\">\n{p}\n</part>" for i, p in enumerate(partials, 1)
    )
    lang_suffix = f"\n\nPlease respond in {output_language}." if output_language.strip() else ""

    if analysis_type == "summary":
        task = _SUMMARY_NOTES if intermediate else (
            "Merge them into a single coherent summary of the whole recording. " + _SUMMARY_FINAL
        )
        return (
            "Below are notes from consecutive parts of one recording, in chronological order. "
            + _SUMMARY_FIDELITY + task + "\n\n" + joined + lang_suffix
        )
    if analysis_type == "action_items":
        return (
            "You are a helpful assistant. Below are action items extracted from consecutive "
            "parts of one recording. Merge them into a single de-duplicated bulleted list, "
            "keeping the owner and any deadline where mentioned. If there are none, say so "
            "explicitly.\n\n" + joined + lang_suffix
        )
    if analysis_type == "custom":
        return (
            "Below are answers produced for consecutive parts of one recording, each "
            "following this instruction:\n\n"
            f"<instruction>\n{custom_prompt}\n</instruction>\n\n"
            "Merge them into a single consolidated answer, removing repetition.\n\n"
            + joined
            + lang_suffix
        )

    raise ValueError(f"Analysis type {analysis_type!r} is not reducible")


# ---------------------------------------------------------------------------
# LLM transport
# ---------------------------------------------------------------------------


class LLMError(RuntimeError):
    """Raised when the LLM endpoint cannot be used at all."""


@dataclass(frozen=True)
class LLMTarget:
    """Everything needed to make one request, kept together.

    Passing base_url/model/key/provider/token-limit as five positional
    arguments through map-reduce meant threading the same tuple through six
    call sites; one object keeps them from drifting apart.
    """

    base_url: str
    model_name: str
    api_key: str = ""
    provider_id: str = ""
    max_output_tokens: int = 1024

    @classmethod
    def from_options(cls, opts: dict) -> "LLMTarget":
        return cls(
            base_url=(opts.get("llm_base_url") or "").rstrip("/"),
            model_name=opts.get("llm_model_name", ""),
            api_key=opts.get("llm_api_key", ""),
            provider_id=opts.get("llm_provider", ""),
            max_output_tokens=int(opts.get("llm_max_output_tokens") or 1024),
        )


def _headers(api_key: str, provider_id: str = "") -> dict:
    """Auth plus whatever else the provider wants (OpenRouter's attribution)."""
    return build_headers(provider_id, api_key)


def chat_payload(provider_id: str, model: str, prompt: str, *, stream: bool, max_tokens: int) -> dict:
    """The chat request body, with thinking turned off where the server allows it.

    Thinking models (Qwen 3.5, Gemma 4, gpt-oss…) otherwise spend the whole
    output allowance reasoning and return an empty answer. Ollama accepts
    ``reasoning_effort: "none"``; other servers may reject an unknown value,
    so it is only sent to Ollama.
    """
    payload = {
        "model": model,
        "messages": [{"role": "user", "content": prompt}],
        "stream": stream,
        "max_tokens": max_tokens,
    }
    if provider_id == "ollama":
        payload["reasoning_effort"] = "none"
    return payload


_ONLY_THOUGHT = (
    "The model spent its whole answer allowance thinking and wrote no answer. "
    "Raise 'Max output tokens' in Settings → AI, or pick a model that does not think first."
)


def _stream_completion(
    target: LLMTarget, prompt: str, on_delta=None, should_cancel=None,
) -> tuple[str, bool]:
    """Stream one completion. Returns (text, cancelled)."""
    payload = chat_payload(
        target.provider_id, target.model_name, prompt,
        stream=True, max_tokens=target.max_output_tokens,
    )
    collected: list[str] = []
    thought = False

    with _req.post(
        chat_url(target.base_url),
        json=payload,
        headers=_headers(target.api_key, target.provider_id),
        stream=True,
        timeout=120,
    ) as resp:
        resp.raise_for_status()
        for raw_line in resp.iter_lines():
            if should_cancel is not None and should_cancel():
                return "".join(collected), True
            if not raw_line:
                continue
            line = raw_line.decode("utf-8") if isinstance(raw_line, bytes) else raw_line
            if line.startswith("data: "):
                line = line[6:]
            if line.strip() == "[DONE]":
                break
            try:
                chunk = _json.loads(line)
            except JSONDecodeError:
                continue
            choice_delta = (chunk.get("choices") or [{}])[0].get("delta", {}) or {}
            delta = choice_delta.get("content", "") or ""
            if choice_delta.get("reasoning") or choice_delta.get("reasoning_content"):
                thought = True
            if delta:
                collected.append(delta)
                if on_delta is not None:
                    on_delta(delta, "".join(collected))

    if thought and not "".join(collected).strip():
        raise LLMError(_ONLY_THOUGHT)
    return "".join(collected), False


def _blocking_completion(target: LLMTarget, prompt: str) -> str:
    """Non-streaming request, used when the server does not support SSE."""
    payload = chat_payload(
        target.provider_id, target.model_name, prompt,
        stream=False, max_tokens=target.max_output_tokens,
    )
    resp = _req.post(
        chat_url(target.base_url),
        json=payload,
        headers=_headers(target.api_key, target.provider_id),
        timeout=600,
    )
    resp.raise_for_status()
    data = resp.json()
    try:
        message = data["choices"][0]["message"]
        content = message["content"] or ""
        if not content.strip() and (message.get("reasoning") or message.get("reasoning_content")):
            raise LLMError(_ONLY_THOUGHT)
        return content
    except (KeyError, IndexError, TypeError) as exc:
        raise LLMError(f"Unexpected response from LLM endpoint: {data!r}") from exc


def run_completion(
    target: LLMTarget, prompt: str, on_delta=None, should_cancel=None,
) -> tuple[str, bool]:
    """Stream a completion, falling back to a plain request when streaming fails.

    Not every OpenAI-compatible server implements SSE (some proxies buffer it
    away entirely, returning a single JSON body). Previously that surfaced as an
    empty analysis with no error; now it retries without streaming.
    """
    try:
        text, cancelled = _stream_completion(target, prompt, on_delta, should_cancel)
        if cancelled or text.strip():
            return text, cancelled
    except _req.RequestException as exc:
        # A connection-level failure is worth one non-streaming retry; an HTTP
        # error status (bad model name, auth) will fail again the same way.
        if isinstance(exc, _req.HTTPError):
            raise
    return _blocking_completion(target, prompt), False


# ---------------------------------------------------------------------------
# Job entrypoint
# ---------------------------------------------------------------------------


def _persist(analysis_id: str, *, text: str | None = None, status: str | None = None,
             prompt: str | None = None) -> None:
    with new_session() as session:
        row = session.get(Analysis, analysis_id)
        if not row:
            return
        if text is not None:
            row.result_text = text
        if status is not None:
            row.status = status
        if prompt is not None:
            row.prompt_used = prompt
        session.add(row)
        session.commit()


def _apply_line_translations(job_id: str, recording_id: str | None, lines: dict[int, str], language: str) -> int:
    """Put each translated line under its line in the transcript. Returns how many matched."""
    if not recording_id or not lines:
        return 0
    with new_session() as session:
        tr = session.exec(select(Transcript).where(Transcript.recording_id == recording_id)).first()
        if not tr:
            return 0
        data = _json.loads(tr.json_data or "{}")
        segments = data.get("segments", [])
        matched = 0
        for index, translation in lines.items():
            if 0 <= index < len(segments):
                segments[index]["translation"] = translation
                segments[index]["translation_language"] = language
                matched += 1
        data["segments"] = segments
        tr.json_data = _json.dumps(data)
        tr.updated_at = time.time()
        session.add(tr)
        session.commit()
    append_job_log(job_id, "INFO", f"Translation placed under {matched} of {len(segments)} lines")
    return matched


def _finish_translation(job_id: str, opts: dict, text: str) -> tuple[str, dict[str, int]]:
    """Saving the model's answer and matching it to transcript lines are separate outcomes."""
    expected = parse_numbered_lines(opts["transcript_full_text"])
    lines = {i: line for i, line in parse_numbered_lines(text).items() if i in expected}
    matched = _apply_line_translations(
        job_id, state.jobs[job_id].get("recording_id"), lines, opts.get("target_language") or "English"
    )
    # Don't discard free-form translated passages when only some lines were numbered.
    result = format_numbered_lines(lines) if matched and matched == len(expected) else text
    return result, {"lines_matched": matched, "lines_total": len(expected)}


def process_analysis_job(job_id: str) -> None:
    """Run the analysis job and stream progress to the SSE queue."""
    job = state.jobs[job_id]
    opts = job["options"]
    analysis_id = job["analysis_id"]
    analysis_type = opts["analysis_type"]

    def _cancelled() -> bool:
        flag = job.get("cancel_flag")
        return bool(flag and flag.is_set())

    try:
        append_job_log(job_id, "INFO", f"Analysis worker started (type={analysis_type})")
        push_event(job_id, "running", 0.05, "Building prompt...")

        target = LLMTarget.from_options(opts)
        provider = get_provider(target.provider_id)
        if provider.cloud and not opts.get("llm_allow_cloud"):
            raise LLMError(
                f"{provider.label} is a hosted service and sending this transcript "
                "there has not been allowed. Enable it in AI Analysis settings first."
            )

        context_tokens = int(opts.get("llm_context_tokens") or 8192)
        full_text = opts["transcript_full_text"]

        input_budget = max(
            512, context_tokens - target.max_output_tokens - _PROMPT_OVERHEAD_TOKENS
        )
        if analysis_type == "translate":
            # A translation is about as long as what it translates, so a part
            # must also fit in what the model may write back.
            input_budget = max(256, min(input_budget, int(target.max_output_tokens * 0.8)))
        needed = estimate_tokens(full_text)

        if needed <= input_budget:
            _single_pass(job_id, analysis_id, opts, target, _cancelled)
        else:
            append_job_log(
                job_id,
                "INFO",
                f"Transcript is ~{needed} tokens, over the {input_budget}-token input budget; "
                "processing in chunks",
            )
            _map_reduce(job_id, analysis_id, opts, target, input_budget, _cancelled)
    except Exception as exc:
        handle_job_error(job_id, exc)
        try:
            _persist(analysis_id, status="error")
        except Exception as db_exc:
            append_job_log(job_id, "ERROR", f"Failed to persist analysis error state: {db_exc}")


def mark_analysis_cancelled(analysis_id: str, partial: str = "") -> None:
    """Put a cancelled analysis into a terminal state on its own row.

    Two callers, and the second is why this is not just a line inside
    ``_finish_cancelled``: the stream can be interrupted mid-generation, or the
    job can be cancelled while it is still queued — in which case the worker
    never reaches this module at all and nothing else would ever move the row
    off "pending". `/api/recordings/{id}/analyses` publishes that status, so
    the analysis showed as still-about-to-run for good.

    "error" rather than "cancelled" because the Analysis row has no separate
    cancelled state, and this is its only other terminal value.
    """
    _persist(analysis_id, text=partial, status="error")


def _finish_cancelled(job_id: str, analysis_id: str, partial: str) -> None:
    push_event(job_id, "cancelled", 0.0, "Cancelled by user.")
    append_job_log(job_id, "INFO", "Analysis job cancelled")
    mark_analysis_cancelled(analysis_id, partial)


def _single_pass(job_id, analysis_id, opts, target, cancelled) -> None:
    prompt = build_analysis_prompt(
        analysis_type=opts["analysis_type"],
        full_text=opts["transcript_full_text"],
        target_language=opts.get("target_language", ""),
        custom_prompt=opts.get("custom_prompt", ""),
        output_language=opts.get("output_language", ""),
    )
    _persist(analysis_id, prompt=prompt)
    push_event(job_id, "running", 0.10, "Connecting to LLM...")

    def _on_delta(delta: str, partial: str) -> None:
        push_event(
            job_id, "streaming", 0.5, "Generating...",
            data={"chunk": delta, "partial": partial},
        )

    text, was_cancelled = run_completion(
        target, prompt, on_delta=_on_delta, should_cancel=cancelled
    )
    if was_cancelled:
        _finish_cancelled(job_id, analysis_id, text)
        return

    coverage = {}
    if opts["analysis_type"] == "translate":
        text, coverage = _finish_translation(job_id, opts, text)
    _persist(analysis_id, text=text, status="done")
    push_event(
        job_id, "done", 1.0, "Analysis complete.",
        data={"result_text": text, "analysis_id": analysis_id, **coverage},
    )
    append_job_log(job_id, "INFO", "Analysis job finished successfully")


def _map_reduce(job_id, analysis_id, opts, target, input_budget, cancelled) -> None:
    analysis_type = opts["analysis_type"]
    chunks = chunk_text(opts["transcript_full_text"], input_budget)
    total = len(chunks)
    # Translation keeps every chunk's output verbatim; the others get merged, so
    # their partials only need to be readable by the reduce step.
    concatenate = analysis_type == "translate"

    _persist(
        analysis_id,
        prompt=_build_map_prompt(
            analysis_type, "<chunked>", 1, total,
            target_language=opts.get("target_language", ""),
            custom_prompt=opts.get("custom_prompt", ""),
            output_language=opts.get("output_language", ""),
        ),
    )

    partials: list[str] = []
    map_span = 0.85 if concatenate else 0.65

    for index, chunk in enumerate(chunks, 1):
        if cancelled():
            _finish_cancelled(job_id, analysis_id, "\n\n".join(partials))
            return

        start = 0.05 + map_span * (index - 1) / total
        push_event(job_id, "running", start, f"Processing part {index} of {total}...")

        prompt = _build_map_prompt(
            analysis_type, chunk, index, total,
            target_language=opts.get("target_language", ""),
            custom_prompt=opts.get("custom_prompt", ""),
            output_language=opts.get("output_language", ""),
        )

        def _on_delta(delta: str, partial: str, _done="\n\n".join(partials)) -> None:
            combined = f"{_done}\n\n{partial}" if _done else partial
            push_event(
                job_id, "streaming", start, f"Processing part {index} of {total}...",
                data={"chunk": delta, "partial": combined},
            )

        text, was_cancelled = run_completion(
            target, prompt,
            on_delta=_on_delta if concatenate else None,
            should_cancel=cancelled,
        )
        if was_cancelled:
            _finish_cancelled(job_id, analysis_id, "\n\n".join(partials + [text]))
            return
        partials.append(text.strip())

    if concatenate:
        result, coverage = _finish_translation(job_id, opts, "\n\n".join(p for p in partials if p))
        _persist(analysis_id, text=result, status="done")
        push_event(
            job_id, "done", 1.0, "Analysis complete.",
            data={"result_text": result, "analysis_id": analysis_id, **coverage},
        )
        append_job_log(job_id, "INFO", f"Analysis finished ({total} chunks, concatenated)")
        return

    if cancelled():
        _finish_cancelled(job_id, analysis_id, "\n\n".join(partials))
        return

    push_event(job_id, "running", 0.75, f"Merging {total} parts...")
    reduce_prompt = _build_reduce_prompt(
        analysis_type, partials,
        custom_prompt=opts.get("custom_prompt", ""),
        output_language=opts.get("output_language", ""),
    )

    # The merged partials can themselves overflow the window on very long
    # recordings; fold them down until they fit before the final pass.
    while estimate_tokens(reduce_prompt) > input_budget and len(partials) > 1:
        folded = []
        for group_start in range(0, len(partials), 2):
            group = partials[group_start:group_start + 2]
            if len(group) == 1:
                folded.append(group[0])
                continue
            text, was_cancelled = run_completion(
                target,
                _build_reduce_prompt(
                    analysis_type, group,
                    custom_prompt=opts.get("custom_prompt", ""),
                    output_language=opts.get("output_language", ""),
                    intermediate=True,
                ),
                should_cancel=cancelled,
            )
            if was_cancelled:
                _finish_cancelled(job_id, analysis_id, "\n\n".join(partials))
                return
            folded.append(text.strip())
        partials = folded
        reduce_prompt = _build_reduce_prompt(
            analysis_type, partials,
            custom_prompt=opts.get("custom_prompt", ""),
            output_language=opts.get("output_language", ""),
        )

    def _on_delta(delta: str, partial: str) -> None:
        push_event(
            job_id, "streaming", 0.85, "Merging parts...",
            data={"chunk": delta, "partial": partial},
        )

    result, was_cancelled = run_completion(
        target, reduce_prompt, on_delta=_on_delta, should_cancel=cancelled
    )
    if was_cancelled:
        _finish_cancelled(job_id, analysis_id, result)
        return

    _persist(analysis_id, text=result, status="done")
    push_event(
        job_id, "done", 1.0, "Analysis complete.",
        data={"result_text": result, "analysis_id": analysis_id},
    )
    append_job_log(job_id, "INFO", f"Analysis finished ({total} chunks, merged)")
