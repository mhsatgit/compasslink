using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private void ShowCapture()
    {
        var dialog = new Window
        {
            Owner = this, Title = "Capture a binding", Background = Brush("Canvas"), Foreground = Brush("Ink"),
            Width = 410, SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, ShowInTaskbar = false
        };
        var panel = new StackPanel { Margin = new Thickness(18) };
        panel.Children.Add(Label("Capture a binding", 22, true));
        panel.Children.Add(Detail("Open binding capture in the Android controller editor. Enter the eight-character capture code shown on the phone."));
        var label = Detail("Android binding capture code");
        panel.Children.Add(label);
        var code = new TextBox
        {
            MaxLength = 8, CharacterCasing = CharacterCasing.Upper, FontSize = 24,
            FontFamily = new System.Windows.Media.FontFamily("Consolas"), TextAlignment = TextAlignment.Center
        };
        AutomationProperties.SetLabeledBy(code, label);
        panel.Children.Add(code);
        var feedback = Detail();
        var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(30) };
        var target = new Surface
        {
            Focusable = true, Visibility = Visibility.Collapsed,
            Background = Brush("Panel"), BorderBrush = Brush("Accent"), BorderThickness = new Thickness(2),
            Padding = new Thickness(12), Child = Label("Press one key or click a mouse button here")
        };
        AutomationProperties.SetName(target, "Focused capture area");
        bool armed = false;
        string captureCode = "";
        object? binding = null;
        string? pendingModifier = null;

        void Stop(string message)
        {
            armed = false;
            timer.Stop();
            target.Visibility = Visibility.Collapsed;
            feedback.Text = message;
        }

        void Accept(object captured)
        {
            if (!armed || !target.IsKeyboardFocusWithin) return;
            binding = captured;
            armed = false;
            dialog.DialogResult = true;
        }

        var begin = ActionButton("Start capture", () =>
        {
            captureCode = code.Text.Trim();
            if (captureCode.Length != 8 || !captureCode.All(Uri.IsHexDigit))
            {
                Stop("Enter the eight-character capture code from Android.");
                code.Focus();
                return;
            }
            armed = true;
            pendingModifier = null;
            feedback.Text = "Capture ends after 30 seconds or when focus leaves the capture area.";
            target.Visibility = Visibility.Visible;
            Keyboard.Focus(target);
            timer.Stop();
            timer.Start();
        }, true);
        var cancel = ActionButton("Cancel", () => dialog.DialogResult = false);
        cancel.IsCancel = true;
        Actions(panel, begin, cancel);
        panel.Children.Add(target);
        panel.Children.Add(feedback);

        timer.Tick += (_, _) => { Stop("Capture expired. Start again while Android is waiting."); begin.Focus(); };
        target.LostKeyboardFocus += (_, _) => { if (armed) Stop("Capture stopped when focus left the capture area."); };
        dialog.Deactivated += (_, _) => { if (armed) Stop("Capture stopped when the window lost focus."); };
        target.PreviewMouseDown += (_, e) =>
        {
            if (!armed || !target.IsKeyboardFocusWithin) return;
            string? button = e.ChangedButton switch
            {
                MouseButton.Left => "LEFT", MouseButton.Right => "RIGHT", MouseButton.Middle => "MIDDLE", _ => null
            };
            if (button is null) return;
            e.Handled = true;
            Accept(new { type = "MOUSE_BUTTON", button });
        };
        target.PreviewKeyDown += (_, e) =>
        {
            if (!armed) return;
            e.Handled = true;
            if (e.IsRepeat) return;
            string? key = CaptureKey(e.Key == Key.System ? e.SystemKey : e.Key);
            if (key is "SHIFT" or "CTRL" or "ALT") { pendingModifier = key; return; }
            if (key is null)
            {
                feedback.Text = "This key is unsupported. Press another key in the capture area.";
                return;
            }
            var modifiers = new List<string>();
            if (Keyboard.Modifiers.HasFlag(ModifierKeys.Control)) modifiers.Add("CTRL");
            if (Keyboard.Modifiers.HasFlag(ModifierKeys.Alt)) modifiers.Add("ALT");
            if (Keyboard.Modifiers.HasFlag(ModifierKeys.Shift)) modifiers.Add("SHIFT");
            Accept(new { type = "KEYBOARD", key, modifiers });
        };
        target.PreviewKeyUp += (_, e) =>
        {
            if (!armed || pendingModifier is null) return;
            string? key = CaptureKey(e.Key == Key.System ? e.SystemKey : e.Key);
            if (key != pendingModifier) return;
            e.Handled = true;
            Accept(new { type = "KEYBOARD", key, modifiers = Array.Empty<string>() });
        };
        dialog.Content = panel;
        dialog.Loaded += (_, _) => code.Focus();
        bool accepted = dialog.ShowDialog() == true;
        timer.Stop();
        if (accepted && binding is not null)
            _ = Command("capture", new { code = captureCode, binding }, _ =>
            {
                Record("Binding sent to the phone");
                MessageBox.Show(this, "Binding sent to the phone.", "CompassLink");
            });
    }

    private static string? CaptureKey(Key key) => key switch
    {
        >= Key.A and <= Key.Z or >= Key.F1 and <= Key.F12 => key.ToString().ToUpperInvariant(),
        >= Key.D0 and <= Key.D9 => ((int)(key - Key.D0)).ToString(),
        Key.Up or Key.Down or Key.Left or Key.Right or Key.Space or Key.Escape or Key.Tab or
            Key.Insert or Key.Delete or Key.Home or Key.End => key.ToString().ToUpperInvariant(),
        Key.Return => "ENTER", Key.Back => "BACKSPACE", Key.Capital => "CAPSLOCK",
        Key.Prior => "PAGEUP", Key.Next => "PAGEDOWN",
        Key.LeftShift or Key.RightShift => "SHIFT",
        Key.LeftCtrl or Key.RightCtrl => "CTRL",
        Key.LeftAlt or Key.RightAlt => "ALT",
        Key.OemMinus => "MINUS", Key.OemPlus => "EQUALS", Key.OemComma => "COMMA", Key.OemPeriod => "PERIOD",
        Key.OemQuestion => "SLASH", Key.OemPipe or Key.OemBackslash => "BACKSLASH",
        Key.OemSemicolon => "SEMICOLON", Key.OemQuotes => "QUOTE", Key.OemOpenBrackets => "LEFTBRACKET",
        Key.OemCloseBrackets => "RIGHTBRACKET", Key.OemTilde => "BACKTICK",
        _ => null
    };
}
