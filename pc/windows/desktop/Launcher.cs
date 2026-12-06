using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyProduct("CompassLink")]
[assembly: System.Reflection.AssemblyTitle("CompassLink")]
[assembly: System.Reflection.AssemblyVersion("1.0.0.0")]

namespace CompassLink
{
    internal sealed class Launcher : Form
    {
        private const string Instance = @"Local\CompassLink.Desktop";
        private static readonly Color Background = ColorTranslator.FromHtml("#050506");
        private static readonly Color PanelColor = ColorTranslator.FromHtml("#101012");
        private static readonly Color ButtonColor = ColorTranslator.FromHtml("#19191D");
        private static readonly Color TextColor = ColorTranslator.FromHtml("#F5F5F7");
        private static readonly Color Muted = ColorTranslator.FromHtml("#B5B5BE");
        private static readonly Color Outline = ColorTranslator.FromHtml("#34343B");
        private static readonly Color Accent = ColorTranslator.FromHtml("#FF3B4E");
        private static readonly Color Primary = ColorTranslator.FromHtml("#C81E36");
        private readonly EventWaitHandle reopen;
        private readonly bool autoOpen;
        private readonly Label status = Caption("Starting receiver…", TextColor, 12, FontStyle.Bold);
        private readonly Label connection = Caption("", Muted, 10, FontStyle.Regular);
        private readonly Label input = Caption("", Muted, 10, FontStyle.Regular);
        private readonly Label activity = Caption("", Muted, 10, FontStyle.Regular);
        private readonly Button dashboard;
        private readonly Button restart;
        private readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer { Interval = 200 };
        private Process receiver;
        private Process usb;
        private DateTime? stopDeadline;
        private int dashboardPort;
        private bool closeAfterStop;
        private bool restartAfterStop;
        private bool openWhenReady;
        private bool startupFailed;
        private DateTime startupDeadline;

        [STAThread]
        private static void Main(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            bool first;
            using (var reopen = new EventWaitHandle(false, EventResetMode.AutoReset, Instance + ".Open"))
            using (var guard = new Mutex(true, Instance, out first))
            {
                if (!first)
                {
                    reopen.Set();
                    return;
                }
                try { Application.Run(new Launcher(reopen, Array.IndexOf(args, "--no-browser") < 0)); }
                finally { guard.ReleaseMutex(); }
            }
        }

        private Launcher(EventWaitHandle reopen, bool autoOpen)
        {
            this.reopen = reopen;
            this.autoOpen = autoOpen;
            openWhenReady = autoOpen;
            Text = "CompassLink";
            Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            ClientSize = new Size(590, 390);
            MinimumSize = new Size(430, 385);
            AutoScaleMode = AutoScaleMode.Dpi;
            BackColor = Background;
            ForeColor = TextColor;
            StartPosition = FormStartPosition.CenterScreen;

            var page = Stack(Background, new Padding(22, 20, 22, 18));
            page.Dock = DockStyle.Top;
            var header = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = new Padding(0, 0, 0, 14) };
            var mark = new PictureBox { Image = Icon.ToBitmap(), SizeMode = PictureBoxSizeMode.Zoom, Size = new Size(38, 38), Margin = new Padding(0, 0, 10, 0), TabStop = false };
            header.Controls.Add(mark);
            header.Controls.Add(Caption("CompassLink", TextColor, 22, FontStyle.Bold));
            page.Controls.Add(header);

            var state = Stack(PanelColor, new Padding(14));
            state.Margin = new Padding(0, 0, 0, 13);
            state.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            state.Controls.Add(status);
            state.Controls.Add(connection);
            state.Controls.Add(input);
            page.Controls.Add(state);

            dashboard = Action("Open dashboard", Primary, OpenDashboard);
            dashboard.Enabled = false;
            restart = Action("Restart receiver", ButtonColor, Restart);
            var actions = new FlowLayoutPanel { AutoSize = true, Margin = new Padding(0), Anchor = AnchorStyles.Left | AnchorStyles.Right };
            actions.Controls.Add(dashboard);
            actions.Controls.Add(restart);
            actions.Controls.Add(Action("Start virtual USB input", ButtonColor, StartUsb));
            actions.Controls.Add(Action("Setup help", ButtonColor, OpenHelp));
            page.Controls.Add(actions);
            page.Controls.Add(activity);
            Controls.Add(new Panel { AutoScroll = true, Dock = DockStyle.Fill, Controls = { page } });
            AcceptButton = dashboard;
            Resize += delegate {
                foreach (var label in new[] { status, connection, input, activity })
                    label.MaximumSize = new Size(Math.Max(200, ClientSize.Width - page.Padding.Horizontal - state.Padding.Horizontal - 24), 0);
            };
            Shown += delegate { StartReceiver(); timer.Start(); };
            timer.Tick += delegate { Monitor(); };
            FormClosing += ClosingLauncher;
            FormClosed += delegate { timer.Dispose(); if (usb != null) usb.Dispose(); };
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            int dark = 1;
            DwmSetWindowAttribute(Handle, 20, ref dark, sizeof(int));
        }

        [DllImport("dwmapi.dll")]
        private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attribute, ref int value, int size);

        private static TableLayoutPanel Stack(Color color, Padding padding)
        {
            return new TableLayoutPanel { AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
                ColumnCount = 1, BackColor = color, Padding = padding };
        }

        private static Label Caption(string text, Color color, float size, FontStyle style)
        {
            return new Label { Text = text, ForeColor = color, Font = new Font("Segoe UI", size, style),
                AutoSize = true, UseMnemonic = false, Margin = new Padding(0, 0, 0, 6) };
        }

        private static Button Action(string text, Color fill, Action click)
        {
            var button = new Button { Text = text, FlatStyle = FlatStyle.Flat, BackColor = fill, ForeColor = TextColor,
                AutoSize = true, MinimumSize = new Size(0, 40), Padding = new Padding(9, 2, 9, 2), Margin = new Padding(0, 0, 8, 8) };
            button.FlatAppearance.BorderColor = fill == Primary ? Accent : Outline;
            button.Click += delegate { click(); };
            return button;
        }

        private void StartReceiver()
        {
            startupFailed = false;
            dashboardPort = 0;
            dashboard.Enabled = false;
            restart.Text = "Restart receiver";
            status.ForeColor = TextColor;
            status.Text = "Starting receiver…";
            connection.Text = input.Text = "";
            var root = AppDomain.CurrentDomain.BaseDirectory;
            var app = Path.Combine(root, "app");
            var start = new ProcessStartInfo(Path.Combine(root, "runtime", "node.exe"), "pc/desktop-runtime.js") {
                WorkingDirectory = app, UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
                StandardOutputEncoding = System.Text.Encoding.UTF8, StandardErrorEncoding = System.Text.Encoding.UTF8,
            };
            start.EnvironmentVariables.Remove("NODE_OPTIONS");
            start.EnvironmentVariables.Remove("NODE_PATH");
            var child = new Process { StartInfo = start, EnableRaisingEvents = true };
            child.OutputDataReceived += delegate(object sender, DataReceivedEventArgs args) { Post(delegate { Receive(child, args.Data); }); };
            child.ErrorDataReceived += delegate(object sender, DataReceivedEventArgs args) {
                if (!String.IsNullOrWhiteSpace(args.Data)) Post(delegate { if (receiver == child) activity.Text = args.Data; });
            };
            child.Exited += delegate { ThreadPool.QueueUserWorkItem(delegate {
                child.WaitForExit();
                Post(delegate { ReceiverExited(child); });
            }); };
            receiver = child;
            try {
                child.Start();
                child.BeginOutputReadLine();
                child.BeginErrorReadLine();
                startupDeadline = DateTime.UtcNow.AddSeconds(45);
            } catch (Win32Exception error) {
                receiver = null;
                child.Dispose();
                ShowFailure("Could not start the bundled runtime. Extract all files from the ZIP. " + error.Message);
            }
        }

        private void Post(Action work)
        {
            if (!IsDisposed && IsHandleCreated)
                try { BeginInvoke(work); } catch (InvalidOperationException) { }
        }

        private void Receive(Process child, string line)
        {
            if (receiver != child || line == null || stopDeadline.HasValue) return;
            var fields = line.Split('\t');
            int port;
            if (fields.Length == 2 && fields[0] == "ready" && Int32.TryParse(fields[1], out port) && port == 8000) {
                dashboardPort = port;
                status.Text = "Receiver running";
                dashboard.Enabled = true;
                if (openWhenReady) { openWhenReady = false; OpenDashboard(); }
            } else if (fields.Length == 3 && fields[0] == "status") {
                connection.Text = fields[1];
                input.Text = fields[2];
            } else if (fields.Length == 2 && fields[0] == "error") { ShowFailure(fields[1]); }
        }

        private void ShowFailure(string message)
        {
            startupFailed = true;
            status.ForeColor = Accent;
            status.Text = "Receiver unavailable";
            connection.Text = message;
            input.Text = "";
            restart.Text = "Start receiver";
        }

        private void OpenDashboard()
        {
            if (dashboardPort == 0) return;
            var address = "http://127.0.0.1:" + dashboardPort + "/";
            try { Process.Start(new ProcessStartInfo(address) { UseShellExecute = true }); }
            catch (Win32Exception) { activity.Text = "Open " + address + " in your web browser."; }
        }

        private void OpenHelp()
        {
            try { Process.Start(new ProcessStartInfo(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "START-HERE.txt")) { UseShellExecute = true }); }
            catch (Win32Exception error) { activity.Text = error.Message; }
        }

        private void StartUsb()
        {
            if (usb != null && !usb.HasExited) { activity.Text = "The virtual USB helper is already running."; return; }
            if (usb != null) usb.Dispose();
            usb = null;
            var file = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app", "native", "USB", "CompassLink.GamepadHost.exe");
            try {
                usb = Process.Start(new ProcessStartInfo(file, "--parent " + Process.GetCurrentProcess().Id) {
                    Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden,
                });
                activity.Text = "Virtual USB helper started. Reopen the Play session to choose it.";
            } catch (Win32Exception error) {
                activity.Text = error.NativeErrorCode == 1223 ? "Windows approval was cancelled." : error.Message;
            }
        }

        private void Monitor()
        {
            if (reopen.WaitOne(0)) {
                if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
                Activate();
                if (autoOpen) {
                    if (dashboardPort == 0) openWhenReady = true;
                    else OpenDashboard();
                }
            }
            if (receiver != null && stopDeadline.HasValue && DateTime.UtcNow >= stopDeadline.Value) {
                try { if (!receiver.HasExited) receiver.Kill(); } catch (InvalidOperationException) { }
                catch (Win32Exception error) { activity.Text = error.Message; }
            } else if (receiver != null && dashboardPort == 0 && !startupFailed && DateTime.UtcNow >= startupDeadline) {
                ShowFailure("Startup timed out. Close applications using the receiver ports, then try again.");
                StopReceiver();
            }
            if (usb != null && usb.HasExited) {
                if (usb.ExitCode != 0) activity.Text = "The virtual USB helper stopped. See Setup help and the dashboard diagnostics.";
                usb.Dispose();
                usb = null;
            }
        }

        private void Restart()
        {
            if (receiver == null) { StartReceiver(); return; }
            restartAfterStop = true;
            StopReceiver();
        }

        private void StopReceiver()
        {
            if (stopDeadline.HasValue) return;
            stopDeadline = DateTime.UtcNow.AddSeconds(12);
            dashboard.Enabled = false;
            dashboardPort = 0;
            if (!startupFailed) status.Text = "Stopping receiver…";
            try { receiver.StandardInput.WriteLine("stop"); receiver.StandardInput.Close(); }
            catch (IOException) { }
            catch (InvalidOperationException) { }
        }

        private void ReceiverExited(Process child)
        {
            if (receiver != child) return;
            receiver = null;
            child.Dispose();
            dashboardPort = 0;
            dashboard.Enabled = false;
            stopDeadline = null;
            if (closeAfterStop) Close();
            else if (restartAfterStop) { restartAfterStop = false; StartReceiver(); }
            else if (!startupFailed) ShowFailure("The receiver exited. Start it again to reconnect your phone.");
        }

        private void ClosingLauncher(object sender, FormClosingEventArgs args)
        {
            if (receiver == null) return;
            args.Cancel = true;
            closeAfterStop = true;
            StopReceiver();
        }
    }
}
