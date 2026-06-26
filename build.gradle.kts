plugins {
	java
	id("org.springframework.boot") version "4.0.6"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "space.harbour"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	// HW4 — durable order-ahead workflow on Temporal.
	implementation("io.temporal:temporal-sdk:1.27.0")
	developmentOnly("org.springframework.boot:spring-boot-docker-compose")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	// Temporal's in-memory test environment (time-skipping) — drives the F1-F6 tests.
	testImplementation("io.temporal:temporal-testing:1.27.0")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The Spring Boot app entry point. The order worker and CLI have their own
// main() methods and are launched with the Gradle tasks below, not via Boot.
springBoot {
	mainClass = "space.harbour.cloud.CloudApplication"
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// Start the Temporal worker (workflow + activities):  ./gradlew orderWorker
tasks.register<JavaExec>("orderWorker") {
	group = "application"
	description = "Starts the Temporal worker for the order-ahead workflow."
	classpath = sourceSets["main"].runtimeClasspath
	mainClass = "space.harbour.cloud.orders.OrderWorker"
}

// Drive a workflow (start / signal / query):  ./gradlew orderCli --args="..."
tasks.register<JavaExec>("orderCli") {
	group = "application"
	description = "CLI to start an order and send signals or queries."
	classpath = sourceSets["main"].runtimeClasspath
	mainClass = "space.harbour.cloud.orders.OrderCli"
}
