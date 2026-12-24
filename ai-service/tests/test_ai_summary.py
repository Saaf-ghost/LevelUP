import asyncio
import json

from app.schemas.summary import ProjectSummaryResult, SummaryCallbackPayload, SummaryJobMessage
from app.services import ollama_service


def test_summary_result_defaults():
    result = ProjectSummaryResult.model_validate({"headline": "At risk", "overallStatus": "AT_RISK"})
    assert result.headline == "At risk"
    assert result.overallStatus == "AT_RISK"
    assert result.risks == []
    assert result.recommendations == []


def test_summary_messages_serialize_camel_case():
    message = SummaryJobMessage(jobId="job-1", projectId=7, facts={"project": {"name": "Demo"}})
    dumped = message.model_dump()
    assert dumped["jobId"] == "job-1"
    assert dumped["projectId"] == 7
    assert dumped["facts"]["project"]["name"] == "Demo"

    callback = SummaryCallbackPayload(
        jobId="job-1",
        projectId=7,
        status="COMPLETED",
        result=ProjectSummaryResult(headline="ok", overallStatus="ON_TRACK"),
    )
    callback_dump = callback.model_dump()
    assert callback_dump["jobId"] == "job-1"
    assert callback_dump["result"]["overallStatus"] == "ON_TRACK"


def test_summarize_project_parses_and_sanitizes(monkeypatch):
    async def fake_generate(prompt, num_predict, temperature=0.2):
        assert "Project delivery data" in prompt
        return json.dumps({
            "headline": " Sprint is healthy ",
            "overallStatus": "healthy",
            "overview": "Project is on track.",
            "healthAssessment": "Score is 85.",
            "progressAssessment": "Most work is done.",
            "risks": [" Risk one ", "", "Risk two"],
            "recommendations": [" Do this ", "   ", "Do that"],
        })

    monkeypatch.setattr(ollama_service, "_generate_json", fake_generate)
    result = asyncio.run(ollama_service.summarize_project({"activeSprint": {"objective": "Sprint 1"}}))

    assert result.headline == "Sprint is healthy"
    assert result.overallStatus == "ON_TRACK"
    assert result.risks == ["Risk one", "Risk two"]
    assert result.recommendations == ["Do this", "Do that"]
