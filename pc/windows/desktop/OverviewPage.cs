using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private Action BuildOverview(Panel panel)
    {
        var header = new DockPanel { LastChildFill = true };
        var art = new DesktopArt.LinkIllustration { Margin = new Thickness(18, 0, 6, 0) };
        DockPanel.SetDock(art, Dock.Right);
        header.Children.Add(art);
        header.SizeChanged += (_, _) => art.Visibility = header.ActualWidth > 610 ? Visibility.Visible : Visibility.Collapsed;
        var connection = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        header.Children.Add(connection);
        var caption = Label("PHONE CONNECTION", 11, true);
        caption.Foreground = Brush("Accent");
        var phone = Label("", 26, true);
        phone.Margin = new Thickness(0, 6, 0, 2);
        var listening = Detail();
        connection.Children.Add(caption);
        connection.Children.Add(phone);
        connection.Children.Add(listening);
        Actions(connection, ActionButton("Pair new phone", () => { ShowPage(1); _ = Pair(); }, true, "Plus"),
            ActionButton("Manage devices", () => ShowPage(1)));
        var surface = new Surface
        {
            Padding = new Thickness(24, 22, 22, 22), Margin = new Thickness(0, 0, 0, 16),
            Child = header, BorderBrush = Brush("Line"), Background = Brush("Panel")
        };
        if (!SystemParameters.HighContrast)
            surface.Background = new LinearGradientBrush(Color.FromRgb(22, 22, 25), Color.FromRgb(42, 18, 17), 0);
        panel.Children.Add(surface);

        var columns = new SplitPanel(panel, 1, 585);
        var inputs = Section(columns.Left, "Windows input", "Keyboard");
        var engine = Detail();
        var xbox = Detail();
        inputs.Children.Add(Label("Keyboard and mouse", 14, true));
        inputs.Children.Add(engine);
        inputs.Children.Add(new Border { Height = 1, Background = Brush("Line"), Margin = new Thickness(0, 9, 0, 12) });
        inputs.Children.Add(Label("Xbox controller", 14, true));
        inputs.Children.Add(xbox);
        Actions(inputs, ActionButton("Diagnostics", () => ShowPage(3)), ActionButton("Enable virtual USB", EnableUsb));

        var motion = Section(columns.Right, "Motion streaming", "Motion");
        var stream = Label("", 19, true);
        var source = Detail();
        var rate = Label("", 18, true);
        var latency = Label("", 18, true);
        motion.Children.Add(stream);
        motion.Children.Add(source);
        Metrics(motion, "Sample rate", rate, "Round trip", latency);
        Actions(motion, ActionButton("View motion", () => ShowPage(2), icon: "Arrow"));
        var recent = Section(panel, "Recent activity", "History");
        var entries = Detail();
        recent.Children.Add(entries);
        return () =>
        {
            bool linked = Active.Exists() || telemetry.Get("connected").On();
            phone.Text = Active.Exists() ? Phone : linked ? "Phone connected" : "Connect your phone";
            listening.Text = linked ? string.Join("   ·   ", new[] { Transport, NetworkSummary() }.Where(t => t.Length > 0))
                : NetworkSummary().TrimEnd('.') + ". Open Connect on Android to pair your phone.";
            engine.Text = Controller.Get("engineMessage").Text("Waiting for receiver");
            xbox.Text = Controller.Get("gamepad").Get("status").Text("Waiting for receiver");
            bool live = telemetry.Get("last").Exists() && !telemetry.Get("stale").On();
            stream.Text = live ? "Streaming" : "Standby";
            source.Text = live ? $"{telemetry.Get("count").Number():N0} samples received" :
                "Open Sensors on Android and tap Start streaming.";
            rate.Text = live && Active.Get("sensorHz").Exists() ? Active.Get("sensorHz").Text() + " Hz" : "—";
            latency.Text = Active.Get("rttMs").Exists() ? Active.Get("rttMs").Text() + " ms" : "—";
            entries.Text = activity.Count == 0 ? "No recent activity" : string.Join("\n", activity.Reverse());
        };
    }
}
