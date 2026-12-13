@echo off
REM Compile and run Campus Canteen (Windows). Needs JDK 17+ and lib\mysql-connector-j-*.jar
if not exist out mkdir out
javac -cp "lib/*" -d out src\*.java || exit /b 1
echo Starting server at http://localhost:8080
java -cp "out;lib/*" Main
