#!/bin/sh
set -e
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
if [ -f "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" ]; then
  if [ -n "$JAVA_HOME" ]; then JAVACMD="$JAVA_HOME/bin/java"; else JAVACMD="java"; fi
  if ! command -v "$JAVACMD" >/dev/null 2>&1; then echo "ERROR: Java is required to run Gradle Wrapper." >&2; exit 1; fi
  exec "$JAVACMD" ${DEFAULT_JVM_OPTS:-} ${JAVA_OPTS:-} ${GRADLE_OPTS:-} "-Dorg.gradle.appname=gradlew" -classpath "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
fi
if command -v gradle >/dev/null 2>&1; then
  exec gradle "$@"
fi
echo "ERROR: gradle-wrapper.jar is missing and no system gradle was found." >&2
exit 1
