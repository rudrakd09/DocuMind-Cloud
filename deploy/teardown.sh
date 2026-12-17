#!/usr/bin/env bash
# Deletes everything deploy/cloud-run.sh created, so nothing keeps billing.
# The Cloud SQL instance is the main cost; deleting it also deletes its data and backups.
set -euo pipefail

PROJECT_ID="${PROJECT_ID:-$(gcloud config get-value project 2>/dev/null)}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-documind}"
SQL_INSTANCE="${SQL_INSTANCE:-documind-db}"
SERVICE_ACCOUNT_NAME="${SERVICE_ACCOUNT_NAME:-documind-run}"

read -r -p "Delete $SERVICE, Cloud SQL instance $SQL_INSTANCE and its data in $PROJECT_ID? Type the instance name to confirm: " answer
[[ "$answer" == "$SQL_INSTANCE" ]] || { echo "Cancelled."; exit 1; }

gcloud run services delete "$SERVICE" --region "$REGION" --project "$PROJECT_ID" --quiet || true
gcloud sql instances delete "$SQL_INSTANCE" --project "$PROJECT_ID" --quiet || true
gcloud secrets delete documind-db-password --project "$PROJECT_ID" --quiet || true
gcloud secrets delete documind-api-key --project "$PROJECT_ID" --quiet || true
gcloud iam service-accounts delete "$SERVICE_ACCOUNT_NAME@$PROJECT_ID.iam.gserviceaccount.com" --project "$PROJECT_ID" --quiet || true
echo "Removed. Container images stay in Artifact Registry (cloud-run-source-deploy) until you delete them."
