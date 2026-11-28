FROM python:3.12-slim
RUN sed -i 's|http://deb.debian.org|https://deb.debian.org|g' /etc/apt/sources.list.d/debian.sources \
    && apt-get update && apt-get install -y --no-install-recommends fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 personaos && useradd --uid 10001 --gid personaos --create-home personaos
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY server.py renderer.py storage.py ./
RUN mkdir -p /data/assets && chown -R personaos:personaos /data
USER 10001:10001
# imageio-ffmpeg supplies its tested static FFmpeg binary, also used by local tests.
ENV PERSONAOS_MEDIA_HOST=0.0.0.0 PERSONAOS_ASSET_ROOT=/data/assets
EXPOSE 7830
ENTRYPOINT ["python","server.py"]
