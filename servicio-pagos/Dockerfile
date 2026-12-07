FROM python:3.12-slim
ENV PYTHONUNBUFFERED=1
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app
RUN useradd -r -u 1001 app
USER app
# Por defecto arranca la API REST; el worker usa: python -m app.worker (ver docker-compose.yml)
CMD ["uvicorn", "app.api:app", "--host", "0.0.0.0", "--port", "8000"]
