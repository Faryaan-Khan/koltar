# syntax=docker/dockerfile:1
#
# Routing gateway (gateway/ + search/mu_search). Standard library only.
#
# Build context: repository root. The resolved local place names from search/build.sh check
# (search/build/local-names.resolved.json) are included when present; without them search
# answers from Photon alone.
#
#   docker build -f deploy/gateway.Dockerfile -t mu-gateway:local .
#
# The live traffic job (mu_routing.traffic_job, set by TRAFFIC_JOB) ships in the same image; it
# needs only the standard library.
FROM python:3.13-slim-bookworm

LABEL org.opencontainers.image.title="mu-gateway" \
      org.opencontainers.image.description="Routing and search gateway for Mauritius and Rodrigues: closures, local place names, live speeds." \
      org.opencontainers.image.licenses="Apache-2.0"

RUN groupadd --system --gid 10001 routing \
 && useradd --system --uid 10001 --gid routing --home-dir /app --shell /usr/sbin/nologin routing

WORKDIR /app
COPY search/mu_search ./mu_search
COPY gateway/mu_gateway ./mu_gateway
COPY valhalla/mu_routing ./mu_routing
# local-names.csv always exists, so the optional resolved file can be matched by a pattern.
COPY search/local-names.csv search/buil[d]/local-names.resolved.jso[n] ./data/

USER 10001:10001
ENV PYTHONPATH=/app \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PORT=8080 \
    LOCAL_NAMES=/app/data/local-names.resolved.json
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s \
  CMD ["python3", "-I", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/health', timeout=4)"]

CMD ["python3", "-m", "mu_gateway"]
