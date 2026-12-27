@echo off
set DIR=%~dp0
if not defined JAVA_HOME goto noJavaHome
set JAVACMD=%JAVA_HOME%\\bin\\java.exe
goto execute
:noJavaHome
set JAVACMD=java.exe
:execute
"%JAVACMD%" %DEFAULT_JVM_OPTS% %JAVA_OPTS% %GRADLE_OPTS% "-Dorg.gradle.appname=gradlew" -classpath "%DIR%gradle\\wrapper\\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
