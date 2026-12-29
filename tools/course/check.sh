#!/bin/sh
# Checks the course: markup, uk/en parity, and that every example really does
# what the text says it does. See app/src/main/assets/courses/README.md.
#
#   tools/course/check.sh                     everything
#   tools/course/check.sh ieee754 floating    lessons whose id contains a word
#   tools/course/check.sh --lang uk switch    one language only
#   tools/course/check.sh --java-home DIR     run the examples on another JDK
#   tools/course/check.sh --ecj ecj.jar       compile with ECJ, as the app does
#   tools/course/check.sh --android-jar JAR   check ART examples against an SDK level
#
# Needs JDK 24 or newer (it reads class files with java.lang.classfile).
set -e
root=$(cd "$(dirname "$0")/../.." && pwd)
learn="$root/app/src/main/java/com/ccs/javadroid/learn"
if [ -z "$COURSE_JDK" ]; then
    for home in "$JAVA_HOME" /opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home; do
        if [ -x "$home/bin/javac" ]; then COURSE_JDK=$home; break; fi
    done
fi
bin=${COURSE_JDK:+$COURSE_JDK/bin/}
out=$(mktemp -d "${TMPDIR:-/tmp}/course-check.XXXXXX")
trap 'rm -rf "$out"' EXIT
"${bin}javac" -d "$out/classes" -encoding UTF-8 \
    "$learn/LessonBlock.java" "$learn/LessonQuiz.java" "$learn/LessonExercise.java" \
    "$learn/InlineMarkup.java" "$learn/LessonSnippetSource.java" "$learn/LessonMarkdown.java" \
    "$root/tools/course/CourseCheck.java"
# LessonSnippetRunner.MIN_ART_SDK: the oldest Android that runs examples on ART.
for sdk in "$ANDROID_HOME" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [ -f "$sdk/platforms/android-34/android.jar" ]; then
        set -- --android-jar "$sdk/platforms/android-34/android.jar" "$@"
        break
    fi
done
"${bin}java" -cp "$out/classes" com.ccs.javadroid.learn.CourseCheck "$root" "$out/work" "$@"
