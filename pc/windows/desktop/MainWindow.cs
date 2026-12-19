using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;

namespace CompassLink;

internal sealed partial class MainWindow : Window
{
    private readonly EventWaitHandle reopen;
    private readonly DispatcherTimer tick = new();
    private readonly string[] pages = ["Overview", "Devices", "Motion", "Controller", "Settings"];
    private readonly ScrollViewer scroll = new() { VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
    private readonly TextBlock status = new();
    private readonly List<Button> nav = [];
    private readonly Queue<string> activity = new();
    private ReceiverClient? receiver;
    private JsonElement devices, telemetry;
    private string receiverStatus = "Starting receiver…";
    private bool busy, polling, transitioning, closing, closeApproved;
    private int page;
    private Action render = () => { };
    private PhoneView? motionView;
    private ReceiverClient? poseSource;
    private long shownPose;
    private TimeSpan lastFrame;
    private string lastNetwork = "", lastInput = "";
    private string lastPhone = "";

    internal MainWindow(EventWaitHandle reopen)
    {
        this.reopen = reopen;
        Title = "CompassLink";
        Width = Math.Min(1160, SystemParameters.WorkArea.Width * .94);
        Height = Math.Min(830, SystemParameters.WorkArea.Height * .94);
        UseLayoutRounding = true;
        SnapsToDevicePixels = true;
        TextOptions.SetTextFormattingMode(this, TextFormattingMode.Display);
        MinWidth = 380;
        MinHeight = 425;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = Brush("Canvas");
        Foreground = Brush("Ink");
        FontFamily = new FontFamily("Segoe UI");
        FontSize = 14;
        Content = BuildShell();
        ShowPage(0);

        tick.Tick += async (_, _) => await Refresh();
        StateChanged += (_, _) => { UpdatePresentation(); RenderShell(); };
        Loaded += async (_, _) =>
        {
            tick.Start();
            await Restart();
            await CheckDriver();
        };
    }

    private void Render()
    {
        RenderShell();
        render();
    }

    private void Record(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return;
        activity.Enqueue($"{DateTime.Now:t}  {text}");
        if (activity.Count > 10) activity.Dequeue();
        Log.Write(text);
    }

    private void UpdatePresentation()
    {
        bool visible = WindowState != WindowState.Minimized && !closing;
        tick.Interval = TimeSpan.FromMilliseconds(!visible ? 750 : page is 2 or 3 ? 125 : 500);
        var source = visible && !transitioning && page == 2 && receiver is { Ready: true } ? receiver : null;
        if (source != poseSource)
        {
            CompositionTarget.Rendering -= PresentPose;
            if (poseSource is { Ready: true } old && old == receiver && !transitioning && !closing)
                _ = Subscribe(old, false);
            poseSource = source;
            if (source != null)
            {
                source.TakePose();
                _ = Subscribe(source, true);
                CompositionTarget.Rendering += PresentPose;
            }
        }
        if (visible && IsLoaded) _ = Refresh();
    }

    private static async Task Subscribe(ReceiverClient child, bool enabled)
    {
        try { await child.Send("poses", new { enabled }); }
        catch (Exception error) { Log.Write(error.Message); }
    }

    private void PresentPose(object? sender, EventArgs args)
    {
        if (args is not RenderingEventArgs frame || lastFrame == frame.RenderingTime) return;
        lastFrame = frame.RenderingTime;
        if (poseSource?.TakePose() is { } pose && pose.Sequence > shownPose)
        {
            motionView?.Update(pose.Orientation);
            shownPose = pose.Sequence;
        }
    }

    private async Task Refresh()
    {
        if (reopen.WaitOne(0))
        {
            if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
            Activate();
        }
        var child = receiver;
        if (polling || closing || transitioning || child?.Ready != true || WindowState == WindowState.Minimized) return;
        polling = true;
        var inviteAtRequest = invitation;
        try
        {
            var data = await child.Send("snapshot");
            if (child != receiver || transitioning || closing) return;
            devices = data.Get("devices");
            telemetry = data.Get("telemetry");
            if (inviteAtRequest is not null && ReferenceEquals(invitation, inviteAtRequest) &&
                devices.Get("expiresAt").Number() != inviteAtRequest.ExpiresAt)
                invitation = null;
            string connected = Active.Exists() ? Connection : "";
            if (connected != lastPhone)
            {
                Record(connected.Length == 0 ? "Phone disconnected" : connected + " connected");
                lastPhone = connected;
            }
            string network = devices.Get("error").Text(devices.Get("last").Get("reason").Text());
            string input = Controller.Get("profileError").Text(Controller.Get("lastStop").Text());
            if (network != lastNetwork) { Record(network); lastNetwork = network; }
            if (input != lastInput) { Record(input); lastInput = input; }
            receiverStatus = devices.Get("error").Text("Receiver running");
            Render();
        }
        catch (Exception error)
        {
            if (child == receiver && !transitioning && !closing)
            {
                receiverStatus = error.Message;
                Render();
            }
        }
        finally
        {
            polling = false;
        }
    }

    private async Task Restart()
    {
        if (transitioning || closing || busy || driverBusy) return;
        transitioning = true;
        shownPose = 0;
        UpdatePresentation();
        receiverStatus = "Starting receiver…";
        devices = telemetry = default;
        invitation = null;
        Render();
        try
        {
            if (receiver is { } previous) await previous.Stop();
            receiver = null;
            if (closing) return;
            var child = new ReceiverClient();
            receiver = child;
            child.Exited += message => Dispatcher.BeginInvoke(() =>
            {
                if (receiver != child || closing) return;
                receiverStatus = message;
                UpdatePresentation();
                devices = telemetry = default;
                invitation = null;
                Record(message);
                Render();
            });
            await child.WaitUntilReady();
            receiverStatus = "Receiver running";
            Record("Receiver started");
        }
        catch (Exception error)
        {
            receiverStatus = error.Message;
            Record(receiverStatus);
            if (receiver is { } failed)
            {
                receiver = null;
                await failed.Stop();
            }
        }
        finally { transitioning = false; UpdatePresentation(); Render(); }
    }

    private async Task Command(string method, object? args = null, Action<JsonElement>? success = null)
    {
        bool exclusive = method != "release";
        if ((exclusive && busy) || closing || transitioning) return;
        if (exclusive) busy = true;
        try
        {
            if (receiver is not { Ready: true } child) throw new IOException("The receiver is offline. Choose Restart receiver.");
            var result = await child.Send(method, args);
            success?.Invoke(result);
        }
        catch (Exception error)
        {
            Record(error.Message);
            MessageBox.Show(this, error.Message, "CompassLink", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally { if (exclusive) busy = false; Render(); await Refresh(); }
    }

    protected override async void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        if (closeApproved) return;
        e.Cancel = true;
        if (closing) return;
        if (driverBusy)
        {
            MessageBox.Show(this, "Wait for the virtual input operation to finish before closing CompassLink.", "CompassLink");
            return;
        }
        closing = true;
        UpdatePresentation();
        tick.Stop();
        receiverStatus = "Releasing inputs and stopping receiver…";
        Render();
        try
        {
            while (transitioning) await Task.Delay(50);
            if (receiver is { } child) await child.Stop();
        }
        catch (Exception error) { Log.Write(error.Message); }
        finally
        {
            usb?.Dispose();
            closeApproved = true;
            Close();
        }
    }

    private JsonElement Controller => telemetry.Get("controller");
    private JsonElement Active => devices.Get("active");
    private string Phone => devices.Get("devices").Items()
        .FirstOrDefault(item => item.Get("id").Text() == Active.Get("deviceId").Text()).Get("name").Text("Phone");
    private string Transport => Active.Get("transport").Text() switch
    {
        "bluetooth" => "Bluetooth",
        "network" => "Local network",
        _ => telemetry.Get("last").Get("connectionMode").Text() switch
        {
            "usb" => "USB debugging (legacy)",
            "wireless" => "Wireless debugging (legacy)",
            _ => ""
        }
    };
    private string Connection => Active.Exists() ? $"{Phone} · {Transport}" :
        telemetry.Get("connected").On() ? $"Phone connected · {Transport}" : "No phone connected";

    private string NetworkSummary() => !devices.Exists() ? "Waiting for receiver" :
        devices.Get("error").Text(!devices.Get("enabled").On() ? "Local connections are off" :
        devices.Get("endpoints").Items().Any() || devices.Get("bluetooth").On() ? "Ready for local connections" :
        "No usable network adapter or Bluetooth connection. Check Settings.");
}
