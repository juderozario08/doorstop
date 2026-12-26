# Doorstop build. Works with GNU Make on Windows, Linux and macOS.
# Every step lives in tools/Build.java, so no shell-specific commands are used here.

JAVA ?= java

.DEFAULT_GOAL := apk
.PHONY: apk install test clean help

# make          signed APK in dist/doorstop.apk
# make install  build, then install on the phone connected over USB
# make test     run the rule tests
# make clean    delete build output (keeps your signing key)
apk install test clean help:
	@$(JAVA) tools/Build.java $@
