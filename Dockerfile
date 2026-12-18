FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
RUN --network=none --mount=type=bind,source=target/runtime-apk,target=/run/gmie-apk,ro \
    --mount=type=bind,source=docker/runtime-apk.sha256,target=/run/gmie-apk.sha256,ro \
    cd /run/gmie-apk && tr -d '\r' < /run/gmie-apk.sha256 > /tmp/runtime-apk.sha256 && \
    sha256sum -c /tmp/runtime-apk.sha256 && apk add --no-network --no-cache --repositories-file /dev/null $(awk '{print "./"$2}' /tmp/runtime-apk.sha256) && \
    rm /tmp/runtime-apk.sha256
WORKDIR /opt/gmie
COPY --chmod=0444 target/gmie.jar app.jar
USER 10001:10001
ENV GMIE_BIND_ADDRESS=0.0.0.0
EXPOSE 18084
ENTRYPOINT ["java", "-jar", "/opt/gmie/app.jar"]
