FROM python:3.12-slim
WORKDIR /srv/backend
COPY backend/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && mkdir -p /data/media && chown -R 10001 /data
COPY backend/*.py ./
COPY frontend /srv/frontend
ENV ISLAND_DB=/data/island.db
ENV ISLAND_MEDIA_DIR=/data/media
USER 10001
EXPOSE 8000
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000", "--no-access-log"]
