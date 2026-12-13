# Used to host the Java backend (for example on Render or Railway).
# Build context = repository root. Dockerfile path = deploy/Dockerfile
FROM eclipse-temurin:21-jdk
WORKDIR /app
COPY . .
RUN mkdir -p out && javac -cp "lib/*" -d out src/*.java
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-cp", "out:lib/*", "Main"]
