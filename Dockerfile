FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /app
COPY src/main/java src
RUN javac -encoding UTF-8 -d classes src/Main.java src/gratis/*.java

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=build /app/classes classes
USER 10001
EXPOSE 10000
ENTRYPOINT ["java","-Xmx128m","-XX:+UseSerialGC","-XX:ActiveProcessorCount=2","-XX:MaxDirectMemorySize=32m","-XX:+ExitOnOutOfMemoryError","-Djdk.httpserver.maxConnections=24","-Dsun.net.httpserver.maxReqTime=5","-Dsun.net.httpserver.maxRspTime=5","-Dsun.net.httpserver.maxReqHeaders=32","-Dsun.net.httpserver.maxReqHeaderSize=8192","-cp","classes","gratis.Demo"]
