# syntax=docker/dockerfile:1
#
# Photon place search for Mauritius and Rodrigues, English and French.
# Build context is the folder prepared by `./build.sh fetch` (build/context):
#   photon.jar, photon_data/, DATA_INFO
FROM eclipse-temurin:21-jre-noble

ARG PHOTON_VERSION=0.7.0

LABEL org.opencontainers.image.title="mu-photon" \
      org.opencontainers.image.description="Photon place search for Mauritius and Rodrigues (en, fr). Map data © OpenStreetMap contributors, ODbL." \
      org.opencontainers.image.licenses="Apache-2.0" \
      org.opencontainers.image.version="${PHOTON_VERSION}"

RUN groupadd --system photon \
 && useradd --system --gid photon --home-dir /photon --shell /usr/sbin/nologin photon

WORKDIR /photon
COPY --chown=photon:photon photon.jar DATA_INFO ./
COPY --chown=photon:photon photon_data ./photon_data

USER photon
ENV JAVA_OPTS="-Xms256m -Xmx512m"
EXPOSE 2322

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /photon/photon.jar \"$@\"", "photon"]
CMD ["-data-dir", "/photon", "-listen-ip", "0.0.0.0", "-listen-port", "2322", "-languages", "en,fr", "-cors-any"]
