FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
WORKDIR /opt/gmie
COPY --chmod=0444 target/gmie.jar app.jar
USER 10001:10001
ENV GMIE_BIND_ADDRESS=0.0.0.0
EXPOSE 18084
ENTRYPOINT ["java", "-jar", "/opt/gmie/app.jar"]
