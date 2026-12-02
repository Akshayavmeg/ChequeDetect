from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    # Required, no default: never hardcode the shared backend<->AI-service key.
    internal_api_key: str

    # M4 OCR. Models are baked into the image: nothing is downloaded at runtime.
    ocr_models_dir: str = "/models/official_models"
    ocr_preload: bool = False  # the Docker image sets OCR_PRELOAD=true; tests/dev leave it off
    ocr_cpu_threads: int = 2  # M3 finding: the Paddle default oversubscribes the CPU
    ocr_max_file_bytes: int = 10 * 1024 * 1024
    ocr_max_pixels: int = 40_000_000
    ocr_max_pdf_pages: int = 5
    ocr_pdf_dpi: int = 300
    ocr_min_field_confidence: float = 0.90  # below this a rule-selected field is flagged for manual review
    ocr_deadline_s: float = 100.0  # stop starting new pages after this (backend read timeout is longer)

    # Signature analysis: the reference dataset is mounted read-only; it is never served as static files.
    signature_dataset_dir: str = "/data/signature-dataset-112"

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")


settings = Settings()
