# Built from the repository root after the jar: mvn -f backend/pom.xml -pl :remote-server -am package -DskipTests
FROM eclipse-temurin:25-jre
RUN useradd --system --home-dir /data shifting && mkdir -p /data && chown shifting /data
COPY remote/server/target/shifting-server.jar /app/shifting-server.jar
COPY remote/deploy/shifting-server /usr/local/bin/shifting-server
ENV SHIFTING_SERVER_DATA=/data
VOLUME /data
USER shifting
EXPOSE 8080
ENTRYPOINT ["shifting-server"]
