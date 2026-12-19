using System.Diagnostics;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private Action BuildMotion(Panel panel)
    {
        var row = new SplitPanel(panel, 1.49, 630);
        var view = Section(row.Left, "Phone orientation", "Phone");
        var model = new PhoneView();
        motionView = model;
        view.Children.Add(model);
        view.SizeChanged += (_, _) => model.Height = Math.Clamp(view.ActualWidth * .80, 268, 414);
        var camera = ActionButton("Face camera", model.FaceCamera);
        camera.ToolTip = "Show the front at the current pose. This changes only the preview.";
        var reset = ActionButton("Reset view", model.Reset, icon: "Refresh");
        reset.ToolTip = "Restore the default camera angle (Home)";
        reset.Padding = camera.Padding = new Thickness(10, 8, 10, 8);
        camera.Margin = new Thickness(0, 0, 0, 8);
        Actions(view, reset, camera).HorizontalAlignment = HorizontalAlignment.Center;
        var hint = Detail("Drag or use the arrow keys to rotate the view.");
        hint.TextAlignment = TextAlignment.Center;
        view.Children.Add(hint);

        var orientation = Section(row.Right, "Rotation angles", "Motion");
        var pitch = new AxisReadout(orientation, "Pitch");
        var yaw = new AxisReadout(orientation, "Yaw");
        var roll = new AxisReadout(orientation, "Roll");
        var bearing = Detail();
        bearing.Margin = new Thickness(0, 14, 0, 0);
        orientation.Children.Add(bearing);

        var stream = Section(row.Right, "Sensor stream", "Network");
        var state = Label("", 16, true);
        stream.Children.Add(state);
        var rateText = Label("", 18, true);
        var sampleText = Label("", 18, true);
        Metrics(stream, "Sample rate", rateText, "Samples", sampleText);
        var source = Detail();
        stream.Children.Add(source);
        var quaternion = Detail();
        quaternion.FontFamily = new FontFamily("Consolas");
        stream.Children.Add(quaternion);

        var sensors = Section(panel, "Sensors and calibration", "Settings");
        var health = Detail();
        var diagnostics = Detail();
        sensors.Children.Add(health);
        sensors.Children.Add(diagnostics);

        // Entering Motion mid-session must not count all previous samples in the first second.
        long? priorCount = null;
        var measurement = new Stopwatch();
        double rate = 0;
        return () =>
        {
            var last = telemetry.Get("last");
            var motion = telemetry.Get("motion");
            bool fresh = last.Exists() && !telemetry.Get("stale").On();
            var q = last.Get("q").Items().Select(item => item.Number()).ToArray();
            // Reopening Motion after streaming stops should still show the last recorded pose.
            if (last.Exists() && telemetry.Get("count").TryGetInt64(out long sequence) && sequence > shownPose)
            {
                model.Update(q);
                shownPose = sequence;
            }
            var pose = fresh ? ReadOrientation(q) : null;
            pitch.Update(pose?.Pitch, 90);
            yaw.Update(pose?.Yaw, 180);
            roll.Update(pose?.Roll, 180);
            bearing.Text = pose?.Yaw is double angle ? $"Heading   {(angle + 360) % 360:0.0}°" : "Heading   —";
            state.Text = fresh ? "Live" : last.Exists() ? "Last known pose" : "Waiting for data";
            state.Foreground = Brush(fresh ? "Accent" : "Ink");
            source.Text = last.Exists() ? SensorName(last.Get("sensor").Text("Unknown sensor")) :
                "Open Sensors on Android and tap Start streaming.";
            quaternion.Text = fresh ? "Quaternion (x, y, z, w)\n" + Vector(last.Get("q"), 4) : "";
            quaternion.Visibility = fresh ? Visibility.Visible : Visibility.Collapsed;
            long count = (long)(telemetry.Get("count").Exists() ? telemetry.Get("count").Number() : 0);
            double elapsed = measurement.Elapsed.TotalSeconds;
            if (!fresh || priorCount is null || count < priorCount.Value)
            {
                rate = double.NaN;
                priorCount = fresh ? count : null;
                measurement.Restart();
            }
            else if (elapsed >= 1)
            {
                rate = (count - priorCount.Value) / elapsed;
                measurement.Restart();
                priorCount = count;
            }
            double phoneRate = Active.Get("sensorHz").Number();
            double displayedRate = double.IsFinite(phoneRate) ? phoneRate : rate;
            string hz = double.IsFinite(displayedRate) ? $"{displayedRate:0.0} Hz" : "Measuring…";
            rateText.Text = fresh ? hz : "—";
            sampleText.Text = count.ToString("N0");
            if (!motion.Exists())
            {
                health.Text = "Start a motion profile on Android to view calibration and mapping data.";
                diagnostics.Visibility = Visibility.Collapsed;
                return;
            }
            diagnostics.Visibility = Visibility.Visible;
            double center = motion.Get("centerAgeMs").Number();
            health.Text = (double.IsFinite(center) ? $"Centered {center / 1000:0.0} s before last sample" :
                "Awaiting calibration on Android") +
                $"   ·   Rejected samples   {motion.Get("invalid").Text()}\n" +
                (motion.Get("stale").On() || motion.Get("age").Number() > 2 ? "Motion data is stale." : "Motion diagnostics received.");
            var mappings = motion.Get("mappings").Items().DefaultIfEmpty(motion);
            diagnostics.Text = string.Join("\n", new[] {
                "Relative   " + Angles(motion.Get("relative").Items().Select(item => item.Number()).ToArray()),
                "Relative quaternion   " + Vector(motion.Get("relative"), 4),
                "Gyroscope   " + Vector(motion.Get("gyro")),
                "Accelerometer   " + Vector(motion.Get("accel"))
            }.Concat(motion.Get("sensors").EnumerateObject().Select(sensor =>
                $"{SensorName(sensor.Name)}   " + (sensor.Value.Get("hz").Exists() ?
                    $"{sensor.Value.Get("hz").Number():0.0} Hz" : sensor.Value.Get("active").On() ? "Measuring" :
                    sensor.Value.Get("available").On() ? "Inactive" : "Unavailable")))
                .Concat(mappings.Select(m => $"{m.Get("source").Text()} → {m.Get("target").Text()}   ·   {Vector(m.Get("output"))}")));
        };
    }

    private static string SensorName(string sensor) => sensor switch
    {
        "gameRotation" or "android.sensor.game_rotation_vector" => "Game rotation vector",
        "rotation" or "android.sensor.rotation_vector" => "Rotation vector",
        "gyroscope" => "Gyroscope",
        "accelerometer" => "Accelerometer",
        _ => sensor
    };

    private static string Vector(JsonElement node, int digits = 2) => node.Exists() ?
        string.Join(" / ", node.Items().Select(item => item.Number().ToString($"F{digits}"))) : "—";

    private sealed class AxisReadout
    {
        private readonly TextBlock number = Label("—", 21, true);
        private readonly LevelBar bar = new();

        internal AxisReadout(Panel panel, string name)
        {
            var row = new DockPanel { Margin = new Thickness(0, 9, 0, 5) };
            var label = Detail(name);
            label.VerticalAlignment = VerticalAlignment.Center;
            row.Children.Add(label);
            number.HorizontalAlignment = HorizontalAlignment.Right;
            row.Children.Add(number);
            panel.Children.Add(row);
            panel.Children.Add(bar);
        }

        internal void Update(double? value, double range)
        {
            number.Text = value.HasValue ? $"{(Math.Abs(value.Value) < .05 ? 0 : value.Value):0.0}°" : "—";
            bar.Set(value / range);
        }
    }

    private static (double Pitch, double? Yaw, double Roll)? ReadOrientation(double[] q)
    {
        if (q.Length != 4 || !q.All(double.IsFinite)) return null;
        // Android SensorManager's rotation-vector pitch, azimuth and roll convention.
        double x = q[0], y = q[1], z = q[2], w = q[3];
        double r01 = 2 * (x * y - z * w), r11 = 1 - 2 * (x * x + z * z);
        double r20 = 2 * (x * z - y * w), r21 = 2 * (y * z + x * w), r22 = 1 - 2 * (x * x + y * y);
        const double degrees = 180 / Math.PI;
        double? yaw = r01 * r01 + r11 * r11 > 1e-10 ? Math.Atan2(r01, r11) * degrees : null;
        return (Math.Asin(-Math.Clamp(r21, -1, 1)) * degrees, yaw, Math.Atan2(-r20, r22) * degrees);
    }

    private static string Angles(double[] q)
    {
        if (ReadOrientation(q) is not { } a) return "—";
        string heading = a.Yaw is double yaw ? $"{yaw:0.0}° / {(yaw + 360) % 360:0.0}°" : "undefined";
        return $"Pitch   {a.Pitch:0.0}°   ·   Yaw / heading   {heading}   ·   Roll   {a.Roll:0.0}°";
    }

    private Action BuildController(Panel panel)
    {
        var session = Section(panel, "Controller session", "Controller");
        var profile = Label("", 18, true);
        var output = Detail();
        var status = Detail();
        var top = new SplitPanel(session, 1.55, 705);
        top.Left.Children.Add(profile);
        top.Left.Children.Add(output);
        top.Left.Children.Add(status);
        var counters = new System.Windows.Controls.Primitives.UniformGrid { Columns = 3 };
        var values = new List<TextBlock>();
        foreach (string name in new[] { "Events", "Dropped", "Errors" })
        {
            var group = new StackPanel();
            var value = Label("", 22, true);
            var label = Detail(name);
            group.Children.Add(label);
            group.Children.Add(value);
            counters.Children.Add(group);
            values.Add(value);
        }
        top.Right.Children.Add(counters);
        Actions(top.Left, ActionButton("Capture key or mouse button", ShowCapture, true),
            ActionButton("Release active inputs", () => _ = Command("release")));

        var columns = new SplitPanel(panel);
        var keyboard = Section(columns.Left, "Keyboard and mouse", "Keyboard");
        var input = Detail();
        var active = Detail();
        keyboard.Children.Add(input);
        keyboard.Children.Add(active);

        var gamepad = Section(columns.Right, "Virtual Xbox controller", "Controller");
        var backend = Detail();
        gamepad.Children.Add(backend);
        var commanded = Section(columns.Right, "Commanded Xbox state");
        var command = Detail();
        commanded.Children.Add(command);
        var readback = Section(columns.Right, "Windows XInput readback");
        var observed = Detail();
        readback.Children.Add(observed);
        var gyro = Section(columns.Left, "Gyroscope and motion output", "Motion");
        var emitted = Detail();
        gyro.Children.Add(emitted);
        var bindings = Section(columns.Left, "Profile bindings", "Settings");
        var controls = Detail();
        bindings.Children.Add(controls);
        (ReceiverClient?, string, bool)? displayed = null;
        return () =>
        {
            var c = Controller;
            var pad = c.Get("gamepad");
            var eventData = c.Get("lastEvent");
            var pointer = c.Get("pointer");
            profile.Text = c.Get("profile").Get("name").Text("No active profile");
            output.Text = $"Output   {c.Get("outputMode").Text("Off")}   ·   " +
                (c.Get("synchronized").On() ? "Profile synchronized" : "Waiting for profile");
            string issue = c.Get("profileError").Text(c.Get("lastStop").Text(
                c.Get("synchronized").On() ? "" : "Open Play on the connected phone."));
            status.Text = issue;
            status.Visibility = issue.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
            values[0].Text = c.Get("events").Text("0");
            values[1].Text = c.Get("dropped").Text("0");
            values[2].Text = c.Get("engineErrors").Text("0");
            values[2].ToolTip = "Input engine errors";
            input.Text = c.Get("engineMessage").Text("Waiting for receiver") +
                $"\nMost recent input   {eventData.Get("label").Text(eventData.Get("control").Text())} {eventData.Get("key").Text()} {eventData.Get("action").Text("—")}" +
                $"\nMouse movement   {pointer.Get("dx").Text("—")} / {pointer.Get("dy").Text("—")} px   ·   Wheel   {pointer.Get("ticks").Text("—")}" +
                $"\nController axis   {c.Get("axis").Get("x").Text("—")} / {c.Get("axis").Get("y").Text("—")}";
            var held = c.Get("held").Items().Select(item =>
                $"{item.Get("label").Text(item.Get("control").Text())} → {item.Get("key").Text()}");
            active.Text = "Active Hold / Toggle outputs   " + string.Join(", ", held.DefaultIfEmpty("None"));
            backend.Text = $"{pad.Get("backend").Text("HIDMaestro / USB/IP")}   ·   {pad.Get("status").Text("Unavailable")}\n" +
                pad.Get("message").Text();
            command.Text = FormatPad(pad.Get("commanded"));
            observed.Text = pad.Get("observed").Exists() ? $"XInput slot {pad.Get("slot").Text()}\n" +
                FormatPad(pad.Get("observed").Get("state")) : "No Windows readback";
            emitted.Text = string.Join("\n", c.Get("motions").Items().Concat(c.Get("gyroscopes").Items()).Select(mapping =>
                $"{mapping.Get("label").Text(mapping.Get("id").Text())}   ·   {mapping.Get("source").Text()} {mapping.Get("mapping").Text()}\n" +
                DescribeMotion(mapping.Get("last"))).DefaultIfEmpty("No motion mapping active"));
            var key = (receiver, c.Get("mappingRevision").Text(), c.Get("synchronized").On());
            if (displayed == key) return;
            displayed = key;
            controls.Text = string.Join("\n", c.Get("controls").Items().Select(control =>
                $"{control.Get("label").Text(control.Get("id").Text())}   " + string.Join(" · ",
                 control.Get("bindings").Items().Select(binding => $"{binding.Get("slot").Text()} → {binding.Get("action").Text()}")))
                 .DefaultIfEmpty("No synchronized profile"));
        };
    }

    private static string FormatPad(JsonElement pad)
    {
        if (!pad.Exists()) return "No controller report";
        var down = new[] { pad.Get("buttons"), pad.Get("dpad") }.Where(group => group.ValueKind == JsonValueKind.Object)
            .SelectMany(group => group.EnumerateObject().Where(entry => entry.Value.On()).Select(entry => entry.Name));
        string Stick(string name) => $"{pad.Get(name).Get("x").Number():0.00} / {pad.Get(name).Get("y").Number():0.00}";
        return $"Buttons   {string.Join(", ", down.DefaultIfEmpty("None"))}\n" +
            $"Left stick   {Stick("leftStick")}   ·   Right stick   {Stick("rightStick")}\n" +
            $"Left trigger   {pad.Get("leftTrigger").Number():P0}   ·   Right trigger   {pad.Get("rightTrigger").Number():P0}";
    }

    private static string DescribeMotion(JsonElement data)
    {
        if (!data.Exists()) return "No emitted output";
        if (data.Get("analog").Exists())
        {
            var axes = data.Get("analog").EnumerateObject().Select(axis => $"{axis.Name} {axis.Value.Number():0.00}");
            return $"Axes   {string.Join(", ", axes.DefaultIfEmpty("Neutral"))}   ·   Digital   " +
                string.Join(", ", data.Get("digital").Items().Select(item => item.Text()).DefaultIfEmpty("None")) +
                $"   ·   Mouse   {data.Get("dx").Text()} / {data.Get("dy").Text()} px   ·   Wheel   {data.Get("ticks").Text()}";
        }
        return data.Get("action").Text() switch
        {
            "stick" => $"Stick   {data.Get("x").Number():0.00} / {data.Get("y").Number():0.00}",
            "mouse" => $"Mouse   {data.Get("dx").Text()} / {data.Get("dy").Text()} px",
            "steering" => $"Steering   {data.Get("direction").Text()} {(data.Get("down").On() ? "down" : "up")}",
            "neutral" => "Neutral",
            _ => "No emitted output"
        };
    }
}
