from typing import Literal, Optional

from pydantic import BaseModel, Field


class SummaryJobMessage(BaseModel):
    jobId: str
    projectId: int
    facts: dict = Field(default_factory=dict)


class ProjectSummaryResult(BaseModel):
    headline: str = ""
    overallStatus: Literal["ON_TRACK", "AT_RISK", "OFF_TRACK", "NO_ACTIVE_SPRINT"] = "NO_ACTIVE_SPRINT"
    overview: str = ""
    healthAssessment: str = ""
    progressAssessment: str = ""
    risks: list[str] = Field(default_factory=list)
    recommendations: list[str] = Field(default_factory=list)


class SummaryCallbackPayload(BaseModel):
    jobId: str
    projectId: int
    status: Literal["PENDING", "RUNNING", "COMPLETED", "FAILED"]
    errorMessage: Optional[str] = None
    result: Optional[ProjectSummaryResult] = None
