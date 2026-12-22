# Multi-stage Dockerfile for Semantic-Cache Engine (Java 21 + Spring Boot 4.1.2 + ONNX Runtime)
# Uses glibc-based Debian/Ubuntu (jammy) because ONNX Runtime & DJL HuggingFace tokenizers require glibc.

FROM maven:3.9.9-eclipse-temurin-21-jammy AS build
WORKDIR /app

COPY pom.xml .
RUN mvn -q -B dependency:go-offline

COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates libgomp1 \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build /app/target/*.jar app.jar
RUN mkdir -p /app/models /app/data && chmod -R 777 /app/data

# Public GitHub Release default so Hugging Face Spaces (and Railway) download the 4 ONNX models automatically
ARG MODEL_BASE_URL="https://github.com/TusharChaudhary-tcc/Semantic-Caching-Engine/releases/download/models-v1"
RUN if [ -n "$MODEL_BASE_URL" ]; then \
      echo "Downloading ONNX models from $MODEL_BASE_URL ..." && \
      curl -fSL "$MODEL_BASE_URL/cross-encoder.onnx" -o /app/models/cross-encoder.onnx && \
      curl -fSL "$MODEL_BASE_URL/tokenizer.json" -o /app/models/tokenizer.json && \
      curl -fSL "$MODEL_BASE_URL/answer-verifier.onnx" -o /app/models/answer-verifier.onnx && \
      curl -fSL "$MODEL_BASE_URL/answer-verifier-tokenizer.json" -o /app/models/answer-verifier-tokenizer.json; \
    else \
      echo "No MODEL_BASE_URL set; mount or copy /app/models separately if needed."; \
    fi

ENV PORT=7860
EXPOSE 7860

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
