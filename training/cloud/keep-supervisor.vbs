' Starts keep-supervisor.sh without a console window (for the PrismSupervisor scheduled task).
folder = CreateObject("Scripting.FileSystemObject").GetParentFolderName(WScript.ScriptFullName)
CreateObject("WScript.Shell").Run """C:\Program Files\Git\bin\bash.exe"" """ & Replace(folder, "\", "/") & "/keep-supervisor.sh""", 0, False
