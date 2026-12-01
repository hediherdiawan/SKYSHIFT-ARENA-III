#!/usr/bin/env bash
set -euo pipefail

PROJECT_ID="${FIREBASE_PROJECT_ID:-gen-lang-client-0865435377}"
REGION="${CLOUD_RUN_REGION:-asia-southeast2}"
SERVICE_NAME="${CLOUD_RUN_SERVICE:-skyshift-arena-ws}"

echo "=== SkyShift Arena III -> Google Cloud Run Deploy ==="
echo "Project : $PROJECT_ID"
echo "Region  : $REGION"
echo "Service : $SERVICE_NAME"

if ! command -v gcloud >/dev/null 2>&1; then
  echo "ERROR: Google Cloud CLI (gcloud) belum terpasang. Install: https://cloud.google.com/sdk/docs/install"
  exit 1
fi

gcloud config set project "$PROJECT_ID"
gcloud services enable run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com --project "$PROJECT_ID"

gcloud run deploy "$SERVICE_NAME" \
  --source "$(cd "$(dirname "$0")" && pwd)" \
  --project "$PROJECT_ID" \
  --region "$REGION" \
  --platform managed \
  --allow-unauthenticated \
  --session-affinity \
  --timeout=3600 \
  --min-instances=0 \
  --max-instances=10 \
  --cpu=1 \
  --memory=512Mi \
  --set-env-vars "NODE_ENV=production,FIREBASE_PROJECT_ID=$PROJECT_ID"

HTTPS_URL="$(gcloud run services describe "$SERVICE_NAME" --project "$PROJECT_ID" --region "$REGION" --format='value(status.url)')"
WSS_URL="${HTTPS_URL/https:\/\//wss:\/\/}/ws"

echo ""
echo "DEPLOYMENT SUKSES!"
echo "HTTP Health : ${HTTPS_URL}/health"
echo "Public WSS  : ${WSS_URL}"

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ENV_FILE="${ROOT_DIR}/.env"
if [ -f "$ENV_FILE" ]; then
  grep -v '^SKYSHIFT_WS_URL=' "$ENV_FILE" > "${ENV_FILE}.tmp" || true
  mv "${ENV_FILE}.tmp" "$ENV_FILE"
fi
echo "SKYSHIFT_WS_URL=${WSS_URL}" >> "$ENV_FILE"
echo "Updated ${ENV_FILE} with SKYSHIFT_WS_URL=${WSS_URL}"
