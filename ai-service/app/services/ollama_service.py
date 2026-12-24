import json
import logging
import httpx
from app.core.config import get_settings
from app.schemas.decomposition import BacklogDecompositionResult
from app.schemas.summary import ProjectSummaryResult

logger = logging.getLogger(__name__)

SYSTEM_PROMPT = """You are an expert Agile Product Owner and Principal Software Architect.
Your task is to analyze the provided Product Requirements Document (PRD) or project specification,
and decompose it into a clean, actionable Agile Backlog.

You MUST respond strictly with valid JSON conforming to this structure:
{
  "document_summary": "High-level overview of the document",
  "requirements": [
    {
      "id": "REQ-1",
      "title": "Short title of the requirement",
      "description": "Functional description",
      "category": "Functional",
      "user_stories": [
        {
          "title": "As a [role], I want [feature], so that [benefit]",
          "user_role": "[role]",
          "action": "[action]",
          "benefit": "[benefit]",
          "acceptance_criteria": [
            "Given [precondition], When [action], Then [expected result]"
          ],
          "tasks": [
            {
              "title": "Technical subtask name",
              "description": "Implementation specifics",
              "effort_points": 3,
              "estimated_hours": 4,
              "priority": "MEDIUM"
            }
          ]
        }
      ]
    }
  ]
}

Guidelines:
1. Ensure every User Story has at least one concrete acceptance criteria written in Given/When/Then format.
2. Break each story down into 2-5 technical tasks (Frontend, Backend, Database, Testing).
3. Use standard Fibonacci numbers for effort_points: 1, 2, 3, 5, 8, or 13.
4. Output raw JSON only. Do NOT wrap in markdown fences or include explanatory text.
"""

SUMMARY_SYSTEM_PROMPT = """You are an experienced Agile delivery lead and project health analyst.
Your task is to write an in-depth delivery summary of a software project from the supplied project data.

You MUST respond strictly with valid JSON conforming to this structure:
{
  "headline": "One sentence, at most 140 characters, with the most important finding",
  "overallStatus": "ON_TRACK" | "AT_RISK" | "OFF_TRACK" | "NO_ACTIVE_SPRINT",
  "overview": "2-3 sentences that summarize the project state",
  "healthAssessment": "2-3 sentences that explain the health score and what drives it",
  "progressAssessment": "2-4 sentences that say whether tasks and the sprint go as planned, with real numbers",
  "risks": ["Up to 5 concrete risks with evidence from the data"],
  "recommendations": ["Up to 5 concrete next steps"]
}

Guidelines:
1. Use only the supplied project data. Never invent numbers, names or tasks.
2. Quote real figures such as points, task counts, days left, health score and member names.
3. Decide whether tasks go as planned by comparing completed points with the share of sprint time used.
4. If there is no active sprint, set overallStatus to NO_ACTIVE_SPRINT and judge the project from backlog, requirements and task data.
5. Keep every risk and recommendation specific, short and actionable.
6. Output raw JSON only. Do NOT wrap in markdown fences or include explanatory text.
"""


async def _generate_json(prompt: str, num_predict: int, temperature: float = 0.2) -> str:
    """Streams one JSON-formatted prompt to local Ollama and returns the cleaned text response."""
    settings = get_settings()
    endpoint = f"{settings.ollama_base_url.rstrip('/')}/api/generate"

    payload = {
        "model": settings.ollama_model,
        "prompt": prompt,
        "format": "json",
        "stream": True,
        "options": {
            "temperature": temperature,
            "top_p": 0.9,
            "num_ctx": 8192,
            "num_predict": num_predict,
        },
    }

    logger.info(f"Sending prompt to Ollama ({settings.ollama_model}) at {endpoint}...")

    # Stream the tokens instead of waiting for one blocking JSON body.
    # CPU-only inference on a 3B model is slow, and a non-streaming request is
    # aborted by Ollama after a few minutes with a bare HTTP 500.
    collected: list[str] = []
    timeout = httpx.Timeout(settings.ollama_timeout_seconds, connect=10.0)
    async with httpx.AsyncClient(timeout=timeout) as client:
        try:
            async with client.stream("POST", endpoint, json=payload) as response:
                if response.status_code == 404:
                    # Ollama answers 404 when the requested model is not pulled locally.
                    await response.aread()
                    try:
                        ollama_error = response.json().get("error", "")
                    except Exception:
                        ollama_error = response.text[:200]
                    raise RuntimeError(
                        f"Ollama model '{settings.ollama_model}' is not available at "
                        f"{settings.ollama_base_url} (HTTP 404: {ollama_error or 'model not found'}). "
                        f"Run 'ollama pull {settings.ollama_model}' or set "
                        f"AI_SERVICE_OLLAMA_MODEL to an installed model (see 'ollama list')."
                    )
                if response.status_code >= 400:
                    await response.aread()
                    raise RuntimeError(
                        f"Ollama inference error: HTTP {response.status_code} from {endpoint}: "
                        f"{response.text[:300]}"
                    )

                async for line in response.aiter_lines():
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        event = json.loads(line)
                    except json.JSONDecodeError:
                        continue
                    if event.get("error"):
                        raise RuntimeError(f"Ollama inference error: {event['error']}")
                    collected.append(event.get("response", ""))
                    if event.get("done"):
                        break
        except httpx.HTTPError as exc:
            logger.error(f"Failed to communicate with Ollama at {endpoint}: {exc}")
            raise RuntimeError(f"Ollama inference error: {exc}") from exc

    model_response_str = "".join(collected).strip()

    if not model_response_str:
        raise ValueError("Ollama returned an empty response body.")

    # Strip any stray markdown codeblock wrappers if present
    if model_response_str.startswith("```json"):
        model_response_str = model_response_str[7:]
    if model_response_str.startswith("```"):
        model_response_str = model_response_str[3:]
    if model_response_str.endswith("```"):
        model_response_str = model_response_str[:-3]
    return model_response_str.strip()


async def decompose_prd(text: str) -> BacklogDecompositionResult:
    """
    Sends the extracted PDF text to local Ollama with format="json".
    Parses and validates the response against BacklogDecompositionResult.
    """
    # Leave room in the context window for the generated backlog JSON.
    max_context_chars = 12000
    cleaned_text = text[:max_context_chars]

    user_prompt = (
        f"Product Requirements Specification:\n\n"
        f"{cleaned_text}\n\n"
        f"Decompose this document into structured Requirements, User Stories, and Technical Tasks."
    )

    model_response_str = await _generate_json(
        f"{SYSTEM_PROMPT}\n\n{user_prompt}",
        num_predict=3072,
        temperature=0.2,
    )

    try:
        parsed_json = json.loads(model_response_str)
        validated_result = BacklogDecompositionResult.model_validate(parsed_json)
        logger.info(
            f"Successfully decomposed backlog: {len(validated_result.requirements)} requirements extracted."
        )
        return validated_result
    except Exception as err:
        logger.error(
            f"Failed to parse or validate Ollama JSON response: {err}\n"
            f"Response was:\n{model_response_str}"
        )
        raise ValueError(f"Malformed LLM JSON output: {err}") from err


_STATUS_ALIASES = {
    "ON_TRACK": "ON_TRACK",
    "HEALTHY": "ON_TRACK",
    "AT_RISK": "AT_RISK",
    "OFF_TRACK": "OFF_TRACK",
    "CRITICAL": "OFF_TRACK",
    "NO_ACTIVE_SPRINT": "NO_ACTIVE_SPRINT",
}


async def summarize_project(facts: dict) -> ProjectSummaryResult:
    """Sends the project facts to local Ollama and returns a validated in-depth summary."""
    facts_json = json.dumps(facts, ensure_ascii=False, default=str)
    user_prompt = (
        "Project delivery data (JSON):\n\n"
        f"{facts_json}\n\n"
        "Write the in-depth project summary for the team based only on this data."
    )

    model_response_str = await _generate_json(
        f"{SUMMARY_SYSTEM_PROMPT}\n\n{user_prompt}",
        num_predict=1200,
        temperature=0.2,
    )

    try:
        parsed_json = json.loads(model_response_str)
        if not isinstance(parsed_json, dict):
            raise ValueError("Summary JSON must be an object")

        for key in ("headline", "overview", "healthAssessment", "progressAssessment"):
            value = parsed_json.get(key)
            parsed_json[key] = "" if value is None else str(value).strip()

        raw_status = str(parsed_json.get("overallStatus", "")).strip().upper().replace(" ", "_").replace("-", "_")
        default_status = "AT_RISK" if facts.get("activeSprint") else "NO_ACTIVE_SPRINT"
        parsed_json["overallStatus"] = _STATUS_ALIASES.get(raw_status, default_status)

        parsed_json["risks"] = [
            str(item).strip() for item in (parsed_json.get("risks") or []) if str(item).strip()
        ][:5]
        parsed_json["recommendations"] = [
            str(item).strip() for item in (parsed_json.get("recommendations") or []) if str(item).strip()
        ][:5]

        result = ProjectSummaryResult.model_validate(parsed_json)
        logger.info(f"Successfully generated in-depth project summary (status {result.overallStatus}).")
        return result
    except Exception as err:
        logger.error(
            f"Failed to parse or validate Ollama summary JSON response: {err}\n"
            f"Response was:\n{model_response_str}"
        )
        raise ValueError(f"Malformed LLM summary JSON output: {err}") from err
