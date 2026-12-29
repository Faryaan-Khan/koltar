# syntax=docker/dockerfile:1
#
# Valhalla routing service for Mauritius and Rodrigues, with the routing data inside.
#
# Build context: repository root, after valhalla/build.sh has written into build/valhalla/:
#   valhalla_tiles.tar   routing graph
#   traffic.tar          live traffic file matching the graph
#   valhalla.json        config used for the build (paths are rewritten at start)
#
#   docker build -f deploy/valhalla.Dockerfile -t mu-valhalla:local .
#
# Valhalla comes from the pyvalhalla wheel on PyPI (same version as the build tools), which has
# x86_64 and arm64 builds. At start the data is copied to the /data volume when the image brings
# a new graph; the gateway shares that volume to update traffic.tar.
FROM python:3.13-slim-bookworm

SHELL ["/bin/bash", "-o", "pipefail", "-c"]

ARG VALHALLA_VERSION=3.9.3

LABEL org.opencontainers.image.title="mu-valhalla" \
      org.opencontainers.image.description="Valhalla routing for Mauritius and Rodrigues (en-GB, fr-FR). Map data © OpenStreetMap contributors, ODbL." \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.version="${VALHALLA_VERSION}"

RUN groupadd --system --gid 10001 routing \
 && useradd --system --uid 10001 --gid routing --home-dir /data --shell /usr/sbin/nologin routing

RUN pip install --no-cache-dir --disable-pip-version-check "pyvalhalla==${VALHALLA_VERSION}"

COPY --chmod=0755 deploy/valhalla/entrypoint.sh /usr/local/bin/routing-entrypoint
COPY deploy/valhalla/configure.py /usr/local/lib/routing/configure.py
COPY build/valhalla/valhalla_tiles.tar build/valhalla/traffic.tar build/valhalla/valhalla.json /opt/routing-data/
RUN sha256sum /opt/routing-data/valhalla_tiles.tar | cut -d' ' -f1 > /opt/routing-data/TILES_SHA256 \
 && mkdir -p /data \
 && chown routing:routing /data

USER 10001:10001
VOLUME ["/data"]
EXPOSE 8002
ENV VALHALLA_THREADS=2 \
    MAX_EXCLUDE_LENGTH_M=200000 \
    MAX_EXCLUDE_VERTICES=5000

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s \
  CMD ["python3", "-I", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8002/status', timeout=4)"]

ENTRYPOINT ["routing-entrypoint"]
