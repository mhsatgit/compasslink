using System.Diagnostics;

namespace CompassLink;

// Run on an STA without creating a visible window or connecting an input device.
internal static class MotionReplay
{
    [STAThread]
    static void Main()
    {
        var client = new ReceiverClient();
        try
        {
            client.WaitUntilReady().GetAwaiter().GetResult();
            var view = new PhoneView();
            if (!Handset.Model.IsFrozen) throw new Exception("Handset mesh must be shared and frozen.");
            void Request(string method, object args) => client.Send(method, args).GetAwaiter().GetResult();
            Request("poses", new { enabled = true });
            long count = 0;
            var watch = Stopwatch.StartNew();
            for (int i = 0; i < 100; i++)
            {
                int samples = i == 0 ? 1000 : 1;
                Request("snapshot", new { samples });
                count += samples;
                var latest = client.TakePose();
                if (latest == null || latest.Sequence != count || client.TakePose() != null)
                    throw new Exception("Preview failed to consume the newest pose exactly once.");
                var q = latest.Orientation;
                if (q.Length != 4 || Math.Abs(q[1] - Math.Sin(count * Math.PI / 360)) > 1e-9)
                    throw new Exception("Orientation changed during IPC.");
                view.Update(q);
                if (i == 20) view.FaceCamera();
                if (i == 40) view.Reset();
            }
            Request("poses", new { enabled = false });
            Request("snapshot", new { samples = 1 });
            if (client.TakePose() != null) throw new Exception("A hidden preview received a sample.");
            Console.WriteLine($"Replayed {count} samples through IPC and 100 WPF transform updates in {watch.ElapsedMilliseconds} ms.");
        }
        finally { client.Stop().GetAwaiter().GetResult(); }
    }
}
