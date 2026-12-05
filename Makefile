JAVA_BIN ?= $(shell if command -v java >/dev/null 2>&1 && java -version >/dev/null 2>&1; then echo java; elif [ -x /opt/homebrew/opt/openjdk/bin/java ]; then echo /opt/homebrew/opt/openjdk/bin/java; else echo java; fi)
MVN_FLAGS ?= -B

.PHONY: all build test run serve clean docker-build docker-run

all: test build

build:
	mvn $(MVN_FLAGS) -DskipTests package

test:
	mvn $(MVN_FLAGS) test

run: test build
	$(JAVA_BIN) -XX:+UseG1GC -Xms256m -Xmx1024m -jar target/voice-audit-engine-1.0.0.jar --calls 100000 --out-dir reports

benchmark-10x: build
	$(JAVA_BIN) -XX:+UseG1GC -Xms256m -Xmx1024m -jar target/voice-audit-engine-1.0.0.jar --calls 250000 --out-dir reports

serve: build
	$(JAVA_BIN) -XX:+UseG1GC -Xms256m -Xmx1024m -jar target/voice-audit-engine-1.0.0.jar --calls 100000 --out-dir reports --serve --port 8080

docker-build:
	docker build -t yubi-voice-audit:1.0.0 .

docker-run: docker-build
	docker run --rm -p 8080:8080 yubi-voice-audit:1.0.0

clean:
	mvn $(MVN_FLAGS) clean
	rm -rf reports
