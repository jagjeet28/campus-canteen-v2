#!/bin/sh
# Compile and run Campus Canteen (macOS / Linux). Needs JDK 17+ and lib/mysql-connector-j-*.jar
mkdir -p out
javac -cp "lib/*" -d out src/*.java || exit 1
echo "Starting server at http://localhost:8080"
java -cp "out:lib/*" Main
