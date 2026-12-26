# Doorstop build. Works with GNU Make on Windows, Linux and macOS.
# Every step lives in tools/Build.java, so no shell-specific commands are used here.

JAVA ?= java

.DEFAULT_GOAL := release
.PHONY: release debug install install-debug test clean help

# make                same as make release
# make release        optimized, signed APK in dist/doorstop.apk
# make debug          unoptimized, debuggable APK in dist/doorstop-debug.apk
# make install        build release, then install on the phone connected over USB
# make install-debug  build debug, then install it next to the release app
# make test           run the rule tests
# make clean          delete build output (keeps your signing key)
release debug install install-debug test clean help:
	@$(JAVA) tools/Build.java $@
