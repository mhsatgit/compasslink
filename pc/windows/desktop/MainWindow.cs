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
    private readonly DispatcherTimer tick = new() { Interval = TimeSpan.FromMilliseconds(65) };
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
    private DateTime nextRead;
    private string lastNetwork = "", lastInput = "";
    private string lastPhone = "";

    internal MainWindow(EventWaitHandle reopen)
    {
        this.reopen = reopen;
        Title = "CompassLink";
        Width = 980;
        Height = 735;
        MinWidth = 380;
        MinHeight = 425;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = Brush("Canvas");
        Foreground = Brush("Ink");
        FontFamily = new FontFamily("Segoe UI");
        FontSize = 14;
        var root = new DockPanel();
        var header = new StackPanel { Margin = new Thickness(20, 14, 20, 2) };
        var brand = new DockPanel { LastChildFill = false, Margin = new Thickness(0, 0, 0, 10) };
        brand.Children.Add(Label("CompassLink", 25, true));
        header.Children.Add(brand);
        var navigation = new WrapPanel();
        foreach (var (name, index) in pages.Select((name, index) => (name, index)))
        {
            var button = ActionButton(name, () => ShowPage(index));
            nav.Add(button);
            navigation.Children.Add(button);
        }
        header.Children.Add(navigation);
        status.Foreground = Brush("Muted");
        status.Margin = new Thickness(0, 1, 0, 8);
        AutomationProperties.SetLiveSetting(status, AutomationLiveSetting.Polite);
        header.Children.Add(status);
        DockPanel.SetDock(header, Dock.Top);
        root.Children.Add(header);
        root.Children.Add(scroll);
        Content = root;
        ShowPage(0);

        tick.Tick += async (_, _) => await Refresh();
        Loaded += async (_, _) =>
        {
            tick.Start();
            await Restart();
            await CheckDriver();
        };
    }

    private static Brush Brush(string name) => (Brush)Application.Current.FindResource(name);

    private static TextBlock Label(string text = "", double size = 14, bool bold = false) =>
        new() { Text = text, FontSize = size, FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal };

    private static TextBlock Detail(string text = "")
    {
        var label = Label(text);
        label.Foreground = Brush("Muted");
        label.Margin = new Thickness(0, 3, 0, 3);
        return label;
    }

    private static Button ActionButton(string text, Action action, bool primary = false)
    {
        var button = new Button { Content = text };
        if (primary)
        {
            button.Background = Brush("Accent");
            button.Foreground = Brush("AccentInk");
        }
        button.Click += (_, _) => action();
        return button;
    }

    private static WrapPanel Actions(Panel parent, params Button[] buttons)
    {
        var row = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) };
        foreach (var button in buttons) row.Children.Add(button);
        parent.Children.Add(row);
        return row;
    }

    private static StackPanel Section(Panel parent, string title)
    {
        var panel = new StackPanel();
        var heading = Label(title, 17, true);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        panel.Children.Add(heading);
        var border = new Border
        {
            Child = panel, Background = Brush("Panel"), BorderBrush = Brush("Line"),
            BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(9),
            Padding = new Thickness(15, 11, 15, 10), Margin = new Thickness(0, 0, 0, 12)
        };
        parent.Children.Add(border);
        return panel;
    }

    private void ShowPage(int index)
    {
        page = index;
        foreach (var (button, i) in nav.Select((button, i) => (button, i)))
        {
            button.Background = Brush(i == page ? "Accent" : "Input");
            button.Foreground = Brush(i == page ? "AccentInk" : "Ink");
            AutomationProperties.SetItemStatus(button, i == page ? "Current page" : "");
        }
        var panel = new StackPanel { Margin = new Thickness(20, 8, 20, 14), MaxWidth = 1040 };
        var heading = Label(index == 1 ? "Devices & Pairing" : index == 3 ? "Controller Diagnostics" : pages[index], 28, true);
        heading.Margin = new Thickness(0, 0, 0, 13);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level1);
        panel.Children.Add(heading);
        scroll.Content = panel;
        scroll.ScrollToTop();
        render = index switch
        {
            1 => BuildDevices(panel),
            2 => BuildMotion(panel),
            3 => BuildController(panel),
            4 => BuildSettings(panel),
            _ => BuildOverview(panel)
        };
        Render();
    }

    private void Render()
    {
        status.Text = receiverStatus;
        render();
    }

    private void Record(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return;
        activity.Enqueue($"{DateTime.Now:t}  {text}");
        if (activity.Count > 10) activity.Dequeue();
        Log.Write(text);
    }

    private async Task Refresh()
    {
        if (reopen.WaitOne(0))
        {
            if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
            Activate();
        }
        var child = receiver;
        if (polling || closing || transitioning || child?.Ready != true || DateTime.UtcNow < nextRead) return;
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
            nextRead = DateTime.UtcNow.AddMilliseconds(page is 2 or 3 ? 25 : 250);
        }
    }

    private async Task Restart()
    {
        if (transitioning || closing || busy || driverBusy) return;
        transitioning = true;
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
        finally { transitioning = false; Render(); }
    }

    private async Task Command(string method, object? args = null, Action<JsonElement>? success = null)
    {
        if (busy || closing || transitioning) return;
        busy = true;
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
        finally { busy = false; Render(); }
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

    private Action BuildOverview(Panel panel)
    {
        var connection = Section(panel, "Connection");
        var phone = Detail();
        var listening = Detail();
        connection.Children.Add(phone);
        connection.Children.Add(listening);
        Actions(connection, ActionButton("Pair new phone", () => { ShowPage(1); _ = Pair(); }, true),
            ActionButton("Manage devices", () => ShowPage(1)), ActionButton("Restart receiver", () => _ = Restart()));
        var inputs = Section(panel, "Windows input");
        var engine = Detail();
        var xbox = Detail();
        inputs.Children.Add(engine);
        inputs.Children.Add(xbox);
        Actions(inputs, ActionButton("Controller diagnostics", () => ShowPage(3)),
            ActionButton("Enable virtual USB", () => EnableUsb()));
        var recent = Section(panel, "Recent activity");
        var entries = Detail();
        recent.Children.Add(entries);
        return () =>
        {
            phone.Text = Connection;
            listening.Text = NetworkSummary();
            engine.Text = "Keyboard and mouse   " + Controller.Get("engineMessage").Text("Waiting for receiver");
            xbox.Text = "Xbox   " + Controller.Get("gamepad").Get("status").Text("Waiting for receiver");
            entries.Text = activity.Count == 0 ? "No recent activity" : string.Join("\n", activity.Reverse());
        };
    }

    private string NetworkSummary() => !devices.Exists() ? "Waiting for receiver" :
        devices.Get("error").Text(!devices.Get("enabled").On() ? "Local connections are off" :
        devices.Get("endpoints").Items().Any() || devices.Get("bluetooth").On() ? "Ready for local connections" :
        "No usable network adapter or Bluetooth connection. Check Settings.");
}
