using System.Runtime.InteropServices;
using System.Security.Principal;
using HIDMaestro;

namespace CompassLink;

internal static class DriverSetup
{
    // Exit codes are shared with the installer and Settings.
    private const int Failed = 1, Missing = 2, Restart = 3;

    internal static async Task<int> Run(string command, WindowsIdentity identity)
    {
        if (command == "--driver-status")
        {
            try
            {
                using var context = new HMContext(HMBackend.Usbip);
                return context.IsDriverInstalled ? 0 : NeedsRestart() ? Restart : Missing;
            }
            catch { return Failed; }
        }
        if (!new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator)) return Failed;

        string root = AppContext.BaseDirectory;
        string pending = Path.Combine(root, "DriverSetup.pending");
        try
        {
            using var log = new StreamWriter(Path.Combine(root, "DriverSetup.log")) { AutoFlush = true };
            Console.SetOut(log);
            Console.SetError(log);
            log.WriteLine($"{DateTimeOffset.Now:O}   CompassLink virtual input verification");
            try
            {
                using var context = new HMContext(HMBackend.Usbip);
                bool available = context.IsDriverInstalled;
                log.WriteLine($"USB/IP host controller available before setup: {available}");
                if (!available && command == "--driver-install")
                {
                    context.InstallDriver();
                    log.WriteLine($"HIDMaestro driver installation result: {context.LastDriverInstall}");
                }
                if (!context.IsDriverInstalled)
                {
                    if (NeedsRestart())
                    {
                        File.WriteAllText(pending, "Windows reported that the USB/IP host controller requires a restart.");
                        log.WriteLine("Windows reported CM_PROB_NEED_RESTART for the USB/IP host controller.");
                        return Restart;
                    }
                    log.WriteLine("The USB/IP host controller is unavailable.");
                    return Missing;
                }

                using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(35));
                await VirtualKeyboard.Verify(context, deadline.Token);
                using (var mouse = VirtualMouse.Create(context))
                {
                    await mouse.WaitForDevice(deadline.Token);
                    log.WriteLine("Windows Raw Input enumerated the virtual mouse. Neutral report submitted.");
                }
                GamepadProbe.Run(log, verify: true, installDriver: false);
                File.Delete(pending);
                log.WriteLine("PASS: USB/IP, keyboard, mouse, Xbox and XInput verified.");
                return 0;
            }
            catch (Exception error)
            {
                log.WriteLine(error);
                if (!NeedsRestart()) return Failed;
                File.WriteAllText(pending, "Windows reported that the USB/IP host controller requires a restart.");
                return Restart;
            }
        }
        catch { return Failed; }
    }

    private static bool NeedsRestart()
    {
        const uint presentService = 0x102;
        const uint problemNeedsRestart = 14;
        const string service = "usbip2_ude";
        if (CM_Get_Device_ID_List_Size(out uint length, service, presentService) != 0 || length is < 2 or > 65536)
            return false;
        var ids = new char[length];
        if (CM_Get_Device_ID_List(service, ids, length, presentService) != 0) return false;
        foreach (string id in new string(ids).Split('\0', StringSplitOptions.RemoveEmptyEntries))
        {
            if (CM_Locate_DevNode(out uint node, id, 0) == 0 &&
                CM_Get_DevNode_Status(out _, out uint problem, node, 0) == 0 && problem == problemNeedsRestart)
                return true;
        }
        return false;
    }

    [DllImport("cfgmgr32.dll", EntryPoint = "CM_Get_Device_ID_List_SizeW", CharSet = CharSet.Unicode)]
    private static extern uint CM_Get_Device_ID_List_Size(out uint length, string filter, uint flags);

    [DllImport("cfgmgr32.dll", EntryPoint = "CM_Get_Device_ID_ListW", CharSet = CharSet.Unicode)]
    private static extern uint CM_Get_Device_ID_List(string filter, [Out] char[] buffer, uint length, uint flags);

    [DllImport("cfgmgr32.dll", EntryPoint = "CM_Locate_DevNodeW", CharSet = CharSet.Unicode)]
    private static extern uint CM_Locate_DevNode(out uint node, string id, uint flags);

    [DllImport("cfgmgr32.dll")]
    private static extern uint CM_Get_DevNode_Status(out uint status, out uint problem, uint node, uint flags);
}
