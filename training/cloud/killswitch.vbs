' Runs killswitch.sh without a console window (for the PrismKillswitch scheduled task).
folder = CreateObject("Scripting.FileSystemObject").GetParentFolderName(WScript.ScriptFullName)
CreateObject("WScript.Shell").Run """C:\Program Files\Git\bin\bash.exe"" """ & Replace(folder, "\", "/") & "/killswitch.sh""", 0, False
