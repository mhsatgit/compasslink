using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Principal;
using Microsoft.Win32.SafeHandles;

namespace CompassLink;

internal static class ProcessOwner
{
    internal static string Of(Process process)
    {
        const uint tokenQuery = 8;
        if (process.SessionId != Process.GetCurrentProcess().SessionId)
            throw new InvalidOperationException("The desktop process is in a different Windows session.");
        if (!OpenProcessToken(process.SafeHandle, tokenQuery, out var token))
            throw new Win32Exception(Marshal.GetLastWin32Error());

        using (token)
        using (var identity = new WindowsIdentity(token.DangerousGetHandle()))
            return identity.User?.Value ?? throw new InvalidOperationException("The desktop account has no SID.");
    }

    [DllImport("advapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool OpenProcessToken(SafeProcessHandle process, uint access, out SafeAccessTokenHandle token);
}
