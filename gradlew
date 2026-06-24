#!/bin/sh
#
# Gradle start-up script for POSIX compatible shells.
#

# Attempt to set APP_HOME
PRG="$0"
while [ -h "$PRG" ] ; do
  ls=$(ls -ld "$PRG")
  link=$(expr "$ls" : '.*-> \(.*\)$')
  if expr "$link" : '/.*' > /dev/null; then
    PRG="$link"
  else
    PRG=$(dirname "$PRG")"/$link"
  fi
done
SAVED="$(pwd)"
APP_HOME="$(cd "$(dirname "$PRG")" && pwd -P)"
cd "$SAVED"

APP_BASE_NAME=$(basename "$0")
APP_HOME="${APP_HOME}"

MAX_FD="maximum"
warn () { echo "$*"; } >&2
die () { echo; echo "$*"; echo; exit 1; } >&2

# OS specific support
cygwin=false
msys=false
darwin=false
nonstop=false
case "$(uname)" in
  CYGWIN* ) cygwin=true ;;
  Darwin*  ) darwin=true ;;
  MSYS* | MINGW* ) msys=true ;;
  NONSTOP* ) nonstop=true ;;
esac

CLASSPATH="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

# Determine the Java command
if [ -n "$JAVA_HOME" ] ; then
  JAVACMD="$JAVA_HOME/bin/java"
  [ -f "$JAVACMD" ] || die "JAVA_HOME ($JAVA_HOME) is incorrect."
else
  JAVACMD="java"
  which java > /dev/null 2>&1 || die "No 'java' executable found. Set JAVA_HOME or add java to PATH."
fi

exec "$JAVACMD" \
  -classpath "$CLASSPATH" \
  org.gradle.wrapper.GradleWrapperMain \
  "$@"
