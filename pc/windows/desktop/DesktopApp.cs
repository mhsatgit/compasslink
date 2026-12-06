using System.Windows;
using System.Threading;

namespace CompassLink;

internal static class DesktopApp
{
    internal const string Instance = @"Local\CompassLink.Desktop";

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
        if (SystemParameters.HighContrast)
        {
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

