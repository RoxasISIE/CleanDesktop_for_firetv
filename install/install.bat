@echo off
rem Startet das Installations-Skript per Doppelklick (ohne PowerShell-Einstellungen aendern zu muessen).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-cleandesktop.ps1" %*
