import asyncio
import json
import logging
import threading
import time
import httpx
import pika
from pika.exceptions import AMQPConnectionError

from app.core.config import get_settings
from app.schemas.summary import SummaryCallbackPayload, SummaryJobMessage
from app.services.ollama_service import summarize_project

logger = logging.getLogger(__name__)


class SummaryRabbitMQWorker:
    """Consumes project summary jobs and posts the AI result back to the Spring Boot backend."""

    def __init__(self):
        self.settings = get_settings()
        self.connection = None
        self.channel = None
        self._is_running = False

    def _connect(self):
        credentials = pika.PlainCredentials(
            self.settings.rabbitmq_user,
            self.settings.rabbitmq_password
        )
        parameters = pika.ConnectionParameters(
            host=self.settings.rabbitmq_host,
            port=self.settings.rabbitmq_port,
            credentials=credentials,
            heartbeat=60,
            blocked_connection_timeout=300,
        )
        return pika.BlockingConnection(parameters)

    def _notify_backend(self, payload: SummaryCallbackPayload):
        url = f"{self.settings.backend_api_base.rstrip('/')}/api/v1/summaries/{payload.jobId}/callback"
        try:
            with httpx.Client(timeout=15.0) as client:
                res = client.post(
                    url,
                    json=payload.model_dump(),
                    headers={"X-AI-Callback-Token": self.settings.backend_callback_token},
                )
                logger.info(f"Backend notified for summary job {payload.jobId} ({payload.status}): HTTP {res.status_code}")
        except Exception as exc:
            logger.error(f"Failed to post summary status to Spring Boot callback: {exc}")

    def _process_message(self, ch, method, properties, body):
        data = None
        try:
            data = json.loads(body.decode("utf-8"))
            job = SummaryJobMessage.model_validate(data)
            logger.info(f"[*] Received summary job: {job.jobId} for project {job.projectId}")

            # Step 1: Tell the backend the AI worker started the job.
            self._notify_backend(SummaryCallbackPayload(
                jobId=job.jobId,
                projectId=job.projectId,
                status="RUNNING"
            ))

            # Step 2: Run Ollama structured project summary.
            loop = asyncio.new_event_loop()
            asyncio.set_event_loop(loop)
            try:
                result = loop.run_until_complete(summarize_project(job.facts))
            finally:
                loop.close()

            # Step 3: Deliver the final summary to Spring Boot.
            self._notify_backend(SummaryCallbackPayload(
                jobId=job.jobId,
                projectId=job.projectId,
                status="COMPLETED",
                result=result
            ))

            ch.basic_ack(delivery_tag=method.delivery_tag)
            logger.info(f"[+] Summary job {job.jobId} successfully processed and acknowledged.")

        except Exception as exc:
            logger.exception(f"[-] Error processing summary job: {exc}")
            try:
                job_id = data.get("jobId", "unknown") if isinstance(data, dict) else "unknown"
                project_id = data.get("projectId", 0) if isinstance(data, dict) else 0
                self._notify_backend(SummaryCallbackPayload(
                    jobId=job_id,
                    projectId=project_id,
                    status="FAILED",
                    errorMessage=str(exc)
                ))
            except Exception:
                pass

            ch.basic_reject(delivery_tag=method.delivery_tag, requeue=False)
            logger.warning(f"[!] Summary message rejected and sent to DLQ: {self.settings.rabbitmq_dlq}")

    def start_consuming(self):
        self._is_running = True
        while self._is_running:
            try:
                logger.info(
                    f"Connecting summary worker to RabbitMQ at "
                    f"{self.settings.rabbitmq_host}:{self.settings.rabbitmq_port}..."
                )
                self.connection = self._connect()
                self.channel = self.connection.channel()

                self.channel.exchange_declare(
                    exchange=self.settings.rabbitmq_exchange,
                    exchange_type="direct",
                    durable=True
                )
                self.channel.exchange_declare(
                    exchange=self.settings.rabbitmq_dlx,
                    exchange_type="direct",
                    durable=True
                )

                # Share the AI dead letter queue so failed summaries are kept for inspection.
                self.channel.queue_declare(queue=self.settings.rabbitmq_dlq, durable=True)
                self.channel.queue_bind(
                    exchange=self.settings.rabbitmq_dlx,
                    queue=self.settings.rabbitmq_dlq,
                    routing_key=self.settings.rabbitmq_summary_dlq_routing_key
                )

                args = {
                    "x-dead-letter-exchange": self.settings.rabbitmq_dlx,
                    "x-dead-letter-routing-key": self.settings.rabbitmq_summary_dlq_routing_key,
                }
                self.channel.queue_declare(
                    queue=self.settings.rabbitmq_summary_queue,
                    durable=True,
                    arguments=args
                )
                self.channel.queue_bind(
                    exchange=self.settings.rabbitmq_exchange,
                    queue=self.settings.rabbitmq_summary_queue,
                    routing_key=self.settings.rabbitmq_summary_routing_key
                )

                self.channel.basic_qos(prefetch_count=1)
                self.channel.basic_consume(
                    queue=self.settings.rabbitmq_summary_queue,
                    on_message_callback=self._process_message
                )

                logger.info(
                    f"[*] Summary worker listening on '{self.settings.rabbitmq_summary_queue}'. Awaiting jobs..."
                )
                self.channel.start_consuming()

            except (AMQPConnectionError, ConnectionResetError) as err:
                if not self._is_running:
                    break
                logger.warning(f"Summary worker RabbitMQ connection lost ({err}). Retrying in 5 seconds...")
                time.sleep(5)
            except Exception as err:
                if not self._is_running:
                    break
                logger.error(f"Unexpected summary worker error: {err}. Retrying in 5 seconds...")
                time.sleep(5)

    def stop(self):
        self._is_running = False
        if self.channel and self.channel.is_open:
            self.channel.stop_consuming()
        if self.connection and self.connection.is_open:
            self.connection.close()


def launch_summary_worker_thread() -> SummaryRabbitMQWorker:
    worker = SummaryRabbitMQWorker()
    thread = threading.Thread(target=worker.start_consuming, daemon=True)
    thread.start()
    return worker
