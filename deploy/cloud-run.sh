#!/usr/bin/env bash
# Deploys DocuMind to Cloud Run, with Cloud SQL (PostgreSQL 17 + pgvector) and Vertex AI.
#
# Run it from the repository root in Cloud Shell, which already has gcloud and bash:
#   bash deploy/cloud-run.sh
#
# Safe to re-run: existing resources are reused and only the service is redeployed.
# Override any setting with an environment variable, e.g. REGION=asia-south1 bash deploy/cloud-run.sh
set -euo pipefail

PROJECT_ID="${PROJECT_ID:-$(gcloud config get-value project 2>/dev/null)}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-documind}"
SQL_INSTANCE="${SQL_INSTANCE:-documind-db}"
SQL_TIER="${SQL_TIER:-db-f1-micro}"
DB_NAME="${DB_NAME:-documind}"
DB_USER="${DB_USER:-documind}"
SERVICE_ACCOUNT_NAME="${SERVICE_ACCOUNT_NAME:-documind-run}"

DB_SECRET="documind-db-password"
KEY_SECRET="documind-api-key"

if [[ -z "$PROJECT_ID" ]]; then
  echo "No project selected. Run: gcloud config set project YOUR_PROJECT_ID" >&2
  exit 1
fi
SERVICE_ACCOUNT="$SERVICE_ACCOUNT_NAME@$PROJECT_ID.iam.gserviceaccount.com"
CONNECTION_NAME="$PROJECT_ID:$REGION:$SQL_INSTANCE"
gcloud config set project "$PROJECT_ID" >/dev/null

step() { printf '\n==> %s\n' "$*"; }

step "Enabling the APIs DocuMind uses"
gcloud services enable \
  run.googleapis.com sqladmin.googleapis.com aiplatform.googleapis.com \
  secretmanager.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com

step "Cloud SQL instance $SQL_INSTANCE"
if gcloud sql instances describe "$SQL_INSTANCE" >/dev/null 2>&1; then
  echo "Already exists."
else
  echo "Creating it. This takes 5 to 10 minutes."
  gcloud sql instances create "$SQL_INSTANCE" \
    --region "$REGION" \
    --database-version POSTGRES_17 \
    --edition ENTERPRISE \
    --tier "$SQL_TIER" \
    --storage-size 10 \
    --storage-auto-increase \
    --backup-start-time 21:30
fi

if ! gcloud sql databases describe "$DB_NAME" --instance "$SQL_INSTANCE" >/dev/null 2>&1; then
  gcloud sql databases create "$DB_NAME" --instance "$SQL_INSTANCE"
fi

step "Database password (Secret Manager: $DB_SECRET)"
if gcloud secrets describe "$DB_SECRET" >/dev/null 2>&1; then
  DB_PASSWORD="$(gcloud secrets versions access latest --secret "$DB_SECRET")"
else
  DB_PASSWORD="$(openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c 32)"
  printf '%s' "$DB_PASSWORD" | gcloud secrets create "$DB_SECRET" --replication-policy automatic --data-file=-
fi
if gcloud sql users list --instance "$SQL_INSTANCE" --format 'value(name)' | grep -qx "$DB_USER"; then
  gcloud sql users set-password "$DB_USER" --instance "$SQL_INSTANCE" --password "$DB_PASSWORD" >/dev/null
else
  gcloud sql users create "$DB_USER" --instance "$SQL_INSTANCE" --password "$DB_PASSWORD"
fi
unset DB_PASSWORD

step "Access key for the web app (Secret Manager: $KEY_SECRET)"
if ! gcloud secrets describe "$KEY_SECRET" >/dev/null 2>&1; then
  openssl rand -hex 20 | tr -d '\n' | gcloud secrets create "$KEY_SECRET" --replication-policy automatic --data-file=-
fi

step "Service account $SERVICE_ACCOUNT"
if ! gcloud iam service-accounts describe "$SERVICE_ACCOUNT" >/dev/null 2>&1; then
  gcloud iam service-accounts create "$SERVICE_ACCOUNT_NAME" --display-name "DocuMind on Cloud Run"
  sleep 10 # new service accounts take a moment to become usable in IAM bindings
fi
for role in roles/aiplatform.user roles/cloudsql.client; do
  gcloud projects add-iam-policy-binding "$PROJECT_ID" \
    --member "serviceAccount:$SERVICE_ACCOUNT" --role "$role" --condition None >/dev/null
done
for secret in "$DB_SECRET" "$KEY_SECRET"; do
  gcloud secrets add-iam-policy-binding "$secret" \
    --member "serviceAccount:$SERVICE_ACCOUNT" --role roles/secretmanager.secretAccessor >/dev/null
done

step "Building and deploying $SERVICE (Cloud Build runs the Dockerfile)"
JDBC_URL="jdbc:postgresql:///$DB_NAME?cloudSqlInstance=$CONNECTION_NAME&socketFactory=com.google.cloud.sql.postgres.SocketFactory&reWriteBatchedInserts=true"
gcloud run deploy "$SERVICE" \
  --source . \
  --region "$REGION" \
  --service-account "$SERVICE_ACCOUNT" \
  --allow-unauthenticated \
  --memory 1Gi \
  --cpu 1 \
  --cpu-boost \
  --timeout 900 \
  --concurrency 20 \
  --min-instances 0 \
  --max-instances 3 \
  --set-env-vars "^|^SPRING_DATASOURCE_URL=$JDBC_URL|SPRING_DATASOURCE_USERNAME=$DB_USER|GOOGLE_CLOUD_PROJECT=$PROJECT_ID|GOOGLE_CLOUD_LOCATION=$REGION|DB_POOL_SIZE=4" \
  --set-secrets "SPRING_DATASOURCE_PASSWORD=$DB_SECRET:latest,DOCUMIND_API_KEY=$KEY_SECRET:latest"

URL="$(gcloud run services describe "$SERVICE" --region "$REGION" --format 'value(status.url)')"
step "Done"
echo "App:        $URL"
echo "Health:     $URL/api/health"
echo "Access key: gcloud secrets versions access latest --secret $KEY_SECRET"
