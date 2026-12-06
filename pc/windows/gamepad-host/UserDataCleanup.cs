using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Principal;
using Microsoft.Win32.SafeHandles;

namespace CompassLink;

internal static class UserDataCleanup
{
    internal static int Run()
    {
        try
        {
            if (Mutex.TryOpenExisting(@"Local\CompassLink.Desktop", out var running))
            {
                running.Dispose();
                return 1;
            }
            var shell = GetShellWindow();
            if (shell == IntPtr.Zero || GetWindowThreadProcessId(shell, out uint id) == 0) return 1;
            using var explorer = Process.GetProcessById((int)id);
            if (explorer.SessionId != Process.GetCurrentProcess().SessionId ||
                !string.Equals(explorer.MainModule?.FileName, Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe"), StringComparison.OrdinalIgnoreCase))
                return 1;
            const uint queryAndDuplicate = 10;
            if (!OpenProcessToken(explorer.SafeHandle, queryAndDuplicate, out var token)) return 1;
            using (token)
            {
                var folderId = new Guid("F1B32785-6FBA-4FCF-9D55-7B8E7F157091");
                int result = SHGetKnownFolderPath(in folderId, 0, token, out IntPtr path);
                try
                {
                    if (result < 0 || Marshal.PtrToStringUni(path) is not { Length: > 0 } profile) return 1;
                    return WindowsIdentity.RunImpersonated(token, () => Remove(Path.Combine(profile, "CompassLink")));
                }
                finally { Marshal.FreeCoTaskMem(path); }
            }
        }
        catch { return 1; }
    }

    private static int Remove(string directory)
    {
        if (!Directory.Exists(directory)) return 0;
        if ((File.GetAttributes(directory) & FileAttributes.ReparsePoint) != 0) return 1;
        foreach (string name in new[] { "identity.json", "devices.json", "network.json", "CompassLink.log", "CompassLink.log.old" })
            File.Delete(Path.Combine(directory, name));
        return 0;
    }

    [DllImport("user32.dll")]
    private static extern IntPtr GetShellWindow();

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr window, out uint id);

    [DllImport("advapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool OpenProcessToken(SafeProcessHandle process, uint access, out SafeAccessTokenHandle token);

    [DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath(in Guid id, uint flags, SafeAccessTokenHandle token, out IntPtr path);
}
