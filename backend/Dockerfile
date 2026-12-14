# GliHub 3.0 Spring Boot 4.2 + OpenJDK 25 LTS Multi-Arch Image
FROM eclipse-temurin:25-jdk-noble AS builder
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B
COPY src src
RUN ./mvnw clean package -DskipTests -B

FROM eclipse-temurin:25-jre-noble
ENV TZ=Asia/Shanghai \
    JVM_GC_OPTS="-XX:+UseG1GC -XX:MaxGCPauseMillis=50" \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=65.0 -XX:MaxDirectMemorySize=128m -XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders -XX:+ExitOnOutOfMemoryError"
WORKDIR /app
COPY --from=builder /build/target/glihub-backend.jar /app/glihub-backend.jar
RUN mkdir -p /data/uploads /data/models /data/edge_snaps

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS $JVM_GC_OPTS -jar /app/glihub-backend.jar"]
