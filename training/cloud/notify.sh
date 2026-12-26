#!/usr/bin/env bash
# notify.sh TITLE MESSAGE: shows a Windows balloon notification for 20 seconds.
TITLE=$1 MESSAGE=$2 powershell.exe -NoProfile -Command "Add-Type -AssemblyName System.Windows.Forms; \$n = New-Object System.Windows.Forms.NotifyIcon; \$n.Icon = [System.Drawing.SystemIcons]::Warning; \$n.Visible = \$true; \$n.ShowBalloonTip(20000, \$env:TITLE, \$env:MESSAGE, 'Warning'); Start-Sleep 20; \$n.Dispose()" > /dev/null 2>&1
