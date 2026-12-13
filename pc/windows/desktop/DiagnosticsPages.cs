using System.Diagnostics;
using System.Text.Json;
using System.Windows.Controls;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private Action BuildMotion(Panel panel)
    {
        var view = Section(panel, "Phone orientation");
        var model = new PhoneView();
        view.Children.Add(model);
        Actions(view, ActionButton("Reset view", model.Reset));
        var angles = Detail();
        var sample = Detail();
        view.Children.Add(angles);
        view.Children.Add(sample);

        var sensors = Section(panel, "Motion sensors and calibration");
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
            if (fresh) model.Update(q);
            angles.Text = fresh ? $"{Angles(q)}\nQuaternion  {Vector(last.Get("q"), 4)}" : "Waiting for live orientation";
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
            sample.Text = $"Source   {last.Get("sensor").Text("—")}   ·   Samples   {count:N0}   ·   " +
                (!fresh ? "Sensor stream is stale or disconnected" :
                    double.IsFinite(displayedRate) ? $"{displayedRate:0.0} Hz" : "Measuring…");
            if (!motion.Exists())
            {
                health.Text = "Start a motion profile on Android to view calibration and mapping data.";
                diagnostics.Text = "";
                return;
            }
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
        "gameRotation" => "Game rotation vector",
        "rotation" => "Rotation vector",
        "gyroscope" => "Gyroscope",
        "accelerometer" => "Accelerometer",
        _ => sensor
    };

    private static string Vector(JsonElement node, int digits = 2) => node.Exists() ?
        string.Join(" / ", node.Items().Select(item => item.Number().ToString($"F{digits}"))) : "—";

    private static string Angles(double[] q)
    {
        if (q.Length != 4 || !q.All(double.IsFinite)) return "—";
        // Android SensorManager's rotation-vector pitch, azimuth and roll convention.
        double x = q[0], y = q[1], z = q[2], w = q[3];
        double r01 = 2 * (x * y - z * w), r11 = 1 - 2 * (x * x + z * z);
        double r20 = 2 * (x * z - y * w), r21 = 2 * (y * z + x * w), r22 = 1 - 2 * (x * x + y * y);
        const double degrees = 180 / Math.PI;
        double signedHeading = Math.Atan2(r01, r11) * degrees;
        string heading = r01 * r01 + r11 * r11 > 1e-10
            ? $"{signedHeading:0.0}° / {(signedHeading + 360) % 360:0.0}°" : "undefined";
        return $"Pitch   {Math.Asin(-Math.Clamp(r21, -1, 1)) * degrees:0.0}°   ·   " +
            $"Yaw / heading   {heading}   ·   Roll   {Math.Atan2(-r20, r22) * degrees:0.0}°";
    }

    private Action BuildController(Panel panel)
    {
        var session = Section(panel, "Controller session");
        var profile = Detail();
        var status = Detail();
        session.Children.Add(profile);
        session.Children.Add(status);
        Actions(session, ActionButton("Capture key or mouse button", ShowCapture, true),
            ActionButton("Release active inputs", () => _ = Command("release")));

        var keyboard = Section(panel, "Keyboard and mouse");
        var input = Detail();
        var active = Detail();
        keyboard.Children.Add(input);
        keyboard.Children.Add(active);

        var gamepad = Section(panel, "Virtual Xbox backend");
        var backend = Detail();
        gamepad.Children.Add(backend);
        var commanded = Section(panel, "Commanded Xbox state");
        var command = Detail();
        commanded.Children.Add(command);
        var readback = Section(panel, "Windows XInput readback");
        var observed = Detail();
        readback.Children.Add(observed);
        var gyro = Section(panel, "Gyroscope and motion output");
        var emitted = Detail();
        gyro.Children.Add(emitted);
        var bindings = Section(panel, "Profile bindings");
        var controls = Detail();
        bindings.Children.Add(controls);
        return () =>
        {
            var c = Controller;
            var pad = c.Get("gamepad");
            var eventData = c.Get("lastEvent");
            var pointer = c.Get("pointer");
            profile.Text = $"{c.Get("profile").Get("name").Text("No active profile")}   ·   " +
                $"Output   {c.Get("outputMode").Text("Off")}   ·   " +
                (c.Get("synchronized").On() ? "Profile synchronized" : "Waiting for profile");
            status.Text = c.Get("profileError").Text(c.Get("lastStop").Text("Open Play on the connected phone.")) +
                $"\nEvents   {c.Get("events").Text("0")}   ·   Dropped   {c.Get("dropped").Text("0")}   ·   Engine errors   {c.Get("engineErrors").Text("0")}";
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
