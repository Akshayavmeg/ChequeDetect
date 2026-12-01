import os

# Must run before any `app.*` module is imported (app.config reads this at
# import time with no default, by design - never hardcode the real secret).
os.environ.setdefault("INTERNAL_API_KEY", "test-only-internal-api-key")
