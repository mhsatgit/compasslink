using System.Windows;
using System.Threading;

namespace CompassLink;

internal static class DesktopApp
{
    internal const string Instance = @"Local\CompassLink.Desktop";

    [System.Runtime.InteropServices.DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(nint window, int attribute, ref int value, int size);

    [STAThread]
    public static void Main()
    {
        using var reopen = new EventWaitHandle(false, EventResetMode.AutoReset, Instance + ".Open");
        using var guard = new Mutex(true, Instance, out bool first);
        if (!first)
        {
            reopen.Set();
            return;
        }

        var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
        app.Resources.MergedDictionaries.Add(new ResourceDictionary
        {
            Source = new Uri("/CompassLink;component/Theme.xaml", UriKind.Relative)
        });
        if (!SystemParameters.HighContrast)
        {
            // Retain native window controls, snap layouts and resizing.
            EventManager.RegisterClassHandler(typeof(Window), Window.LoadedEvent, new RoutedEventHandler((sender, _) =>
            {
                if (sender is not Window window || !OperatingSystem.IsWindowsVersionAtLeast(10, 0, 19041)) return;
                int dark = 1;
                DwmSetWindowAttribute(new System.Windows.Interop.WindowInteropHelper(window).Handle, 20, ref dark, sizeof(int));
            }));
        }
        if (SystemParameters.HighContrast)
        {
            app.Resources["Rail"] = SystemColors.WindowBrush;
            app.Resources["Selected"] = SystemColors.WindowBrush;
            app.Resources["SelectedLine"] = SystemColors.HighlightBrush;
            app.Resources["Primary"] = SystemColors.HighlightBrush;
            app.Resources["Outline"] = SystemColors.WindowTextBrush;
            app.Resources["Canvas"] = SystemColors.WindowBrush;
            app.Resources["Panel"] = SystemColors.WindowBrush;
            app.Resources["Input"] = SystemColors.ControlBrush;
            app.Resources["Ink"] = SystemColors.WindowTextBrush;
            app.Resources["Muted"] = SystemColors.WindowTextBrush;
            app.Resources["Line"] = SystemColors.WindowTextBrush;
            app.Resources["Accent"] = SystemColors.HighlightBrush;
            app.Resources["AccentInk"] = SystemColors.HighlightTextBrush;
        }
        try { app.Run(new MainWindow(reopen)); }
        finally { guard.ReleaseMutex(); }
    }
}

