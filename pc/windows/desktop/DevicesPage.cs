using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private sealed record Invitation(BitmapImage Image, string Code, long ExpiresAt);
    private Invitation? invitation;

    private Task Pair() => Command("pair", success: result =>
    {
        using var source = new MemoryStream(Convert.FromBase64String(result.Get("png").Text()));
        var image = new BitmapImage();
        image.BeginInit();
        image.CacheOption = BitmapCacheOption.OnLoad;
        image.StreamSource = source;
        image.EndInit();
        image.Freeze();
        invitation = new Invitation(image, result.Get("code").Text(), (long)result.Get("expiresAt").Number());
    });

    private Action BuildDevices(Panel panel)
    {
        var identity = Section(panel, "Receiver identity");
        var name = Detail();
        var phone = Detail();
        identity.Children.Add(name);
        identity.Children.Add(phone);

        var pairing = Section(panel, "Pair a phone");
        pairing.Children.Add(Detail("In CompassLink on Android, open Connect and choose Scan QR or Enter pairing code."));
        var invite = new StackPanel();
        pairing.Children.Add(invite);
        var qr = new Image { Width = 236, Height = 236, MaxWidth = 236, HorizontalAlignment = HorizontalAlignment.Left };
        AutomationProperties.SetName(qr, "CompassLink pairing QR code");
        RenderOptions.SetBitmapScalingMode(qr, BitmapScalingMode.NearestNeighbor);
        invite.Children.Add(qr);
        var code = Label("", 25, true);
        code.FontFamily = new FontFamily("Consolas");
        invite.Children.Add(code);
        var expiry = Detail();
        invite.Children.Add(expiry);
        var pair = ActionButton("Pair new phone", () => _ = Pair(), true);
        var cancel = ActionButton("Cancel pairing", () => _ = Command("cancel", success: _ => invitation = null));
        Actions(pairing, pair, cancel);

        var known = Section(panel, "Paired phones");
        var list = new StackPanel();
        known.Children.Add(list);

        var diagnostics = Section(panel, "Connection and discovery");
        var detail = Detail();
        diagnostics.Children.Add(detail);
        string listKey = "";
        return () =>
        {
            name.Text = devices.Get("name").Text("Receiver starting") +
                (devices.Get("id").Exists() ? "\nReceiver ID   " + devices.Get("id").Text() : "");
            phone.Text = Connection;
            var current = invitation;
            if (current is not null && DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() >= current.ExpiresAt)
                invitation = current = null;
            invite.Visibility = current is null ? Visibility.Collapsed : Visibility.Visible;
            cancel.Visibility = current is null ? Visibility.Collapsed : Visibility.Visible;
            pair.IsEnabled = receiver?.Ready == true && !busy &&
                (devices.Get("endpoints").Items().Any() || devices.Get("bluetooth").On());
            qr.Source = current?.Image;
            if (current is not null)
            {
                code.Text = current.Code;
                double seconds = Math.Ceiling((current.ExpiresAt - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) / 1000.0);
                expiry.Text = $"Invitation expires in {Math.Max(0, seconds):0} s";
            }

            string activeId = Active.Get("deviceId").Text();
            string next = devices.Get("devices").Text("[]") + activeId;
            if (next != listKey)
            {
                listKey = next;
                list.Children.Clear();
                foreach (var device in devices.Get("devices").Items())
                {
                    string id = device.Get("id").Text();
                    string label = device.Get("name").Text();
                    list.Children.Add(Label(label, 15, true));
                    list.Children.Add(Detail(id == activeId ? "Connected" :
                        $"Last connection   {Timestamp(device.Get("lastConnected"), "Never")}"));
                    var rename = ActionButton("Rename", () => Rename(id, label));
                    var revoke = ActionButton("Revoke", () =>
                    {
                        if (MessageBox.Show(this, $"Revoke {label}? This phone will need to pair again.", "Revoke phone",
                            MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes)
                            _ = Command("revoke", new { id });
                    });
                    AutomationProperties.SetName(rename, $"Rename {label}");
                    AutomationProperties.SetName(revoke, $"Revoke {label}");
                    Actions(list, rename, revoke);
                }
                if (list.Children.Count == 0) list.Children.Add(Detail("No paired phones"));
            }

            var previous = devices.Get("last");
            detail.Text = string.Join("\n", new[]
            {
                NetworkSummary(), EndpointSummary(), DiscoverySummary(),
                Active.Exists() ? $"TLS authenticated at {Active.Get("receiver").Text()}\n" +
                    $"RTT   {Active.Get("rttMs").Text("Measuring")} ms   ·   Sample age   {Active.Get("sampleAgeMs").Text("—")} ms\n" +
                    $"Parse errors   {Active.Get("parseErrors").Text()}   ·   Queue limit events   {Active.Get("backpressure").Text()}" :
                    previous.Exists() ? $"{previous.Get("reason").Text()}   {Timestamp(previous.Get("disconnectedAt"))}" : ""
            }.Where(line => line.Length > 0));
        };
    }

    private string EndpointSummary() => string.Join("\n", devices.Get("endpoints").Items().Select(endpoint =>
        $"{endpoint.Get("host").Text()}:{endpoint.Get("port").Text()}   ·   {endpoint.Get("adapter").Text()}"));

    private string DiscoverySummary() => devices.Get("discoveryError").Exists()
        ? $"Discovery issue   {devices.Get("discoveryError").Text()}. Try QR pairing." :
        devices.Get("endpoints").Items().Any() ? "Local discovery active" : "Local discovery waiting for a receiver address";

    private static string Timestamp(JsonElement date, string fallback = "")
    {
        double ms = date.Number();
        if (ms is >= 0 and <= 253402300799999)
            return DateTimeOffset.FromUnixTimeMilliseconds((long)ms).LocalDateTime.ToString("g");
        return date.ValueKind == JsonValueKind.String && DateTimeOffset.TryParse(date.Text(), out var parsed)
            ? parsed.LocalDateTime.ToString("g") : fallback;
    }

    private void Rename(string id, string name)
    {
        var dialog = new Window
        {
            Owner = this, Title = "Rename phone", Width = 375, SizeToContent = SizeToContent.Height,
            ResizeMode = ResizeMode.NoResize, WindowStartupLocation = WindowStartupLocation.CenterOwner,
            Background = Brush("Canvas"), Foreground = Brush("Ink"), ShowInTaskbar = false
        };
        var panel = new StackPanel { Margin = new Thickness(18) };
        var label = Detail("Phone name");
        panel.Children.Add(label);
        var field = new TextBox { Text = name, MaxLength = 63 };
        AutomationProperties.SetLabeledBy(field, label);
        panel.Children.Add(field);
        var save = ActionButton("Save", () =>
        {
            if (field.Text.Trim().Length > 0) dialog.DialogResult = true;
        }, true);
        save.IsDefault = true;
        var cancel = ActionButton("Cancel", () => dialog.DialogResult = false);
        cancel.IsCancel = true;
        Actions(panel, save, cancel);
        dialog.Content = panel;
        dialog.Loaded += (_, _) => { field.Focus(); field.SelectAll(); };
        if (dialog.ShowDialog() == true) _ = Command("rename", new { id, name = field.Text.Trim() });
    }
}
