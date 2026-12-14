FROM eclipse-temurin:25.0.5_8-jdk-noble AS build
WORKDIR /build
COPY --chmod=0755 mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY pom.xml ./
RUN ./mvnw -B -ntp dependency:go-offline
COPY src/main/ src/main/
RUN ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:25.0.5_8-jre-noble
RUN groupadd --gid 10001 gtog \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin gtog
WORKDIR /app
COPY --from=build /build/target/gtog-0.0.1-SNAPSHOT.jar /app/gtog.jar
ENV GTOG_REQUIRE_EXTERNAL_CONFIG=true TZ=UTC
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/gtog.jar"]
