using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private static string UsbFolder => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "CompassLink", "Input");
    private static string UsbHost => Path.Combine(UsbFolder, "CompassLink.GamepadHost.exe");
    private string driverStatus = "Checking USB/IP host controller…";
    private bool driverBusy;
    private Process? usb;

    private Action BuildSettings(Panel panel)
    {
        var columns = new SplitPanel(panel, 1, 655);
        var network = Section(columns.Left, "Network and discovery", "Network");
        var summary = Detail();
        network.Children.Add(summary);
        network.Children.Add(new Border { Height = 1, Margin = new Thickness(0, 10, 0, 10), Background = Brush("Line") });
        var enabled = new CheckBox { Content = "Allow secure phone connections" };
        network.Children.Add(enabled);
        network.Children.Add(Detail("Choose the adapters CompassLink can use. Leave all clear to use private IPv4 addresses automatically."));
        var adapters = new StackPanel();
        network.Children.Add(adapters);
        var checks = new List<CheckBox>();
        var methods = Detail();
        Actions(network, ActionButton("Apply network settings", () => _ = Command("configure", new
        {
            enabled = enabled.IsChecked == true,
            interfaces = checks.Where(check => check.IsChecked == true).Select(check => (string)check.Content).ToArray()
        }), true), ActionButton("Refresh adapters", () => _ = Command("refresh")));
        var connections = Section(columns.Left, "Connection methods", "Devices");
        connections.Children.Add(methods);

        var driver = Section(columns.Right, "Virtual USB input", "Usb");
        var usbStatus = Detail();
        driver.Children.Add(usbStatus);
        driver.Children.Add(Detail("HIDMaestro 2.3.0 uses the signed usbip-win2 host controller by Vadym Hrynchyshyn. Enable virtual USB to play with Xbox or USB HID keyboard and mouse profiles."));
        Actions(driver, ActionButton("Enable virtual USB", EnableUsb, true),
            ActionButton("Verify driver", () => _ = VerifyDriver(false)),
            ActionButton("Repair driver", () => _ = VerifyDriver(true)));

        var info = Section(columns.Right, "Installation and help", "Help");
        info.Children.Add(Detail($"CompassLink {GetType().Assembly.GetName().Version?.ToString(3)}   ·   Windows x64\nInstalled at {AppContext.BaseDirectory}"));
        info.Children.Add(Detail("Use the same Wi-Fi, hotspot or USB tethering network as the phone. " +
            "On a trusted network, set the Windows network profile to Private if the system firewall blocks pairing."));
        Actions(info, ActionButton("Restart receiver", () => _ = Restart()),
            ActionButton("View log", () => ShowLog(Log.FilePath, "CompassLink log")),
            ActionButton("Driver verification log", () => ShowLog(Path.Combine(UsbFolder, "DriverSetup.log"), "Driver verification")),
            ActionButton("Open Windows network settings", () => OpenWindowsSettings("ms-settings:network-status")));

        string key = "";
        string selection = "";
        return () =>
        {
            summary.Text = string.Join("\n", new[] { NetworkSummary(), EndpointSummary(), DiscoverySummary() }.Where(s => s.Length != 0));
            var configured = devices.Get("interfaces").Items().Select(item => item.Text()).ToHashSet();
            string saved = devices.Get("interfaces").Text() + ":" + devices.Get("enabled").Text();
            bool preserve = selection == saved;
            var checkedNames = preserve ? checks.Where(c => c.IsChecked == true).Select(c => (string)c.Content).ToHashSet() : configured;
            var names = devices.Get("available").Items().Select(item => item.Get("adapter").Text())
                .Concat(configured).Concat(checkedNames).Distinct().Order().ToArray();
            string next = string.Join("|", names) + ":" + saved;
            if (next != key)
            {
                key = next;
                selection = saved;
                if (!preserve) enabled.IsChecked = devices.Get("enabled").On();
                adapters.Children.Clear();
                checks.Clear();
                foreach (string name in names)
                {
                    var check = new CheckBox { Content = name, IsChecked = checkedNames.Contains(name) };
                    checks.Add(check);
                    adapters.Children.Add(check);
                }
            }
            methods.Text = "Wi-Fi, hotspot and USB tethering use secure TCP " + devices.Get("port").Text("8766") +
                "\nBluetooth   " + (devices.Get("bluetooth").On() ? "Available" : "Unavailable. Check Windows Bluetooth and make the PC discoverable.") +
                (devices.Get("bluetoothDiagnostics").Exists() ? $"\nRFCOMM TLS connections   {devices.Get("bluetoothDiagnostics").Get("accepted").Text()}" : "");
            usbStatus.Text = driverStatus + "\n" +
                Controller.Get("gamepad").Get("message").Text("Virtual USB helper not connected");
        };
    }

    private async Task CheckDriver()
    {
        if (driverBusy || closing) return;
        try
        {
            int exit = await DriverProcess("--driver-status", false);
            if (closing || driverBusy) return;
            driverStatus = exit switch
            {
                0 when File.Exists(Path.Combine(UsbFolder, "DriverSetup.pending")) =>
                    "USB/IP host controller detected. Choose Verify driver to finish setup after restart.",
                0 => "USB/IP host controller detected",
                2 => "USB/IP host controller missing or unavailable. Choose Repair driver.",
                3 => "Windows must restart. After signing in, choose Verify driver to finish setup.",
                _ => $"USB/IP host controller status unavailable (code {exit}). Choose Verify driver."
            };
        }
        catch (Exception error)
        {
            if (!driverBusy && !closing) driverStatus = error.Message;
        }
        Render();
    }

    private async Task VerifyDriver(bool repair)
    {
        if (driverBusy || closing) return;
        string action = repair ? "Repair" : "Verify";
        string description = repair ?
            "Allow CompassLink to install or repair the signed usbip-win2 host controller if it is unavailable, then test the virtual devices?" :
            "Allow CompassLink to briefly create and release a virtual keyboard, mouse and Xbox controller to verify the driver?";
        if (MessageBox.Show(this, description, action + " virtual USB driver", MessageBoxButton.YesNo,
            MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;

        driverBusy = true;
        driverStatus = $"{action} in progress…";
        Render();
        try
        {
            int exit = await DriverProcess(repair ? "--driver-install" : "--driver-verify", true);
            driverStatus = exit switch
            {
                0 => "Verified USB/IP, virtual keyboard, mouse and Xbox XInput",
                2 => "USB/IP host controller unavailable. Choose Repair driver.",
                3 => "Windows must restart. After signing in, choose Verify driver to finish setup.",
                _ => $"Driver verification failed (code {exit}). Open the driver verification log and retry."
            };
        }
        catch (Win32Exception error) when (error.NativeErrorCode == 1223)
        {
            driverStatus = "Windows approval was declined. Driver setup did not run.";
        }
        catch (Exception error) { driverStatus = error.Message; }
        finally { driverBusy = false; Record(driverStatus); Render(); }
    }

    private async Task<int> DriverProcess(string mode, bool elevate)
    {
        if (!File.Exists(UsbHost)) throw new IOException("The virtual USB helper is missing. Run CompassLink Setup again.");
        var info = UsbStartInfo(elevate);
        info.ArgumentList.Add(mode);
        return await Task.Run(async () =>
        {
            using var process = Process.Start(info) ?? throw new IOException("Windows could not start the virtual USB helper.");
            await process.WaitForExitAsync();
            return process.ExitCode;
        });
    }

    private static ProcessStartInfo UsbStartInfo(bool elevate) =>
        new(UsbHost)
        {
            UseShellExecute = elevate, Verb = elevate ? "runas" : "", WorkingDirectory = UsbFolder,
            CreateNoWindow = !elevate, WindowStyle = ProcessWindowStyle.Hidden
        };

    private async void EnableUsb()
    {
        if (driverBusy || closing) return;
        if (usb is { HasExited: false })
        {
            MessageBox.Show(this, "Virtual USB is enabled for this CompassLink session.", "CompassLink");
            return;
        }
        if (MessageBox.Show(this, "Enable the Xbox and virtual keyboard/mouse backend for this CompassLink session? " +
            "Windows will ask for administrator approval.", "Enable virtual USB", MessageBoxButton.YesNo,
            MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        if (!File.Exists(UsbHost))
        {
            MessageBox.Show(this, "The virtual USB helper is missing. Run CompassLink Setup again.", "CompassLink");
            return;
        }
        var info = UsbStartInfo(true);
        info.ArgumentList.Add("--parent");
        info.ArgumentList.Add(Environment.ProcessId.ToString(System.Globalization.CultureInfo.InvariantCulture));
        driverBusy = true;
        try
        {
            usb?.Dispose();
            var process = await Task.Run(() => Process.Start(info) ?? throw new IOException("Windows could not start the virtual USB helper."));
            usb = process;
            driverStatus = "Starting virtual USB. If Play is active on Android, end the session and tap Play again.";
            _ = WatchUsb(process);
        }
        catch (Win32Exception error) when (error.NativeErrorCode == 1223) { driverStatus = "Virtual USB approval was cancelled."; }
        catch (Exception error) { driverStatus = error.Message; }
        finally { driverBusy = false; Record(driverStatus); Render(); }
    }

    private async Task WatchUsb(Process process)
    {
        try
        {
            await process.WaitForExitAsync();
            if (closing || usb != process) return;
            driverStatus = $"Virtual USB stopped (code {process.ExitCode}). Check the driver and try again.";
            Record(driverStatus);
            Render();
        }
        catch (Exception error) when (error is InvalidOperationException or Win32Exception) { }
    }

    private void OpenWindowsSettings(string address)
    {
        try { Process.Start(new ProcessStartInfo(address) { UseShellExecute = true }); }
        catch (Exception error) { MessageBox.Show(this, error.Message, "Windows Settings"); }
    }

    private void ShowLog(string path, string title)
    {
        string content;
        try { content = File.Exists(path) ? File.ReadAllText(path) : "No log entries yet."; }
        catch (Exception error) { content = error.Message; }
        var dialog = new Window
        {
            Title = title, Owner = this, Width = 670, Height = 415, ShowInTaskbar = false,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, Background = Brush("Canvas")
        };
        var field = new TextBox
        {
            FontFamily = new System.Windows.Media.FontFamily("Consolas"), FontSize = 13,
            Margin = new Thickness(14), Padding = new Thickness(12),
            Text = content, IsReadOnly = true, TextWrapping = TextWrapping.Wrap,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto
        };
        AutomationProperties.SetName(field, title);
        dialog.Content = field;
        dialog.ShowDialog();
    }
}
