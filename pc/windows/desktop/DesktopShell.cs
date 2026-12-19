using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;

namespace CompassLink;

internal sealed partial class MainWindow
{
    private readonly TextBlock pageTitle = Label("", 30, true);
    private readonly TextBlock phoneStatus = Label("", 13, true);
    private readonly Ellipse receiverLight = new() { Width = 8, Height = 8 };
    private readonly Ellipse phoneLight = new() { Width = 7, Height = 7 };
    private readonly List<TextBlock> navLabels = [];
    private readonly List<System.Windows.Shapes.Path> navIcons = [];

    private static Brush Brush(string name) => (Brush)Application.Current.FindResource(name);

    private static TextBlock Label(string text = "", double size = 14, bool bold = false) =>
        new() { Text = text, FontSize = size, FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal };

    private static TextBlock Detail(string text = "") => new()
    {
        Text = text, Foreground = Brush("Muted"), Margin = new Thickness(0, 3, 0, 3),
        FontSize = 13, LineHeight = 21
    };

    private static Button ActionButton(string text, Action action, bool primary = false, string? icon = null)
    {
        var button = new Button { Content = text };
        if (primary)
        {
            button.Background = Brush("Primary");
            button.BorderBrush = Brush("Accent");
            button.Foreground = Brush("AccentInk");
        }
        if (icon != null)
        {
            var content = new DockPanel();
            var graphic = DesktopArt.Icon(icon, Brush(primary ? "AccentInk" : "Ink"), 16);
            graphic.Margin = new Thickness(0, 0, 8, 0);
            content.Children.Add(graphic);
            content.Children.Add(Label(text, 13, true));
            button.Content = content;
            AutomationProperties.SetName(button, text);
        }
        button.Click += (_, _) => action();
        return button;
    }

    private static WrapPanel Actions(Panel parent, params Button[] buttons)
    {
        var row = new WrapPanel { Margin = new Thickness(0, 12, 0, -6) };
        foreach (var button in buttons) row.Children.Add(button);
        parent.Children.Add(row);
        return row;
    }

    private static void Metrics(Panel panel, string first, TextBlock left, string second, TextBlock right)
    {
        var grid = new System.Windows.Controls.Primitives.UniformGrid
        {
            Columns = 2, Margin = new Thickness(0, 10, 0, 10)
        };
        foreach (var (name, value) in new[] { (first, left), (second, right) })
        {
            var group = new StackPanel();
            var caption = Detail(name);
            caption.FontSize = 12;
            caption.Margin = new Thickness(0);
            group.Children.Add(caption);
            group.Children.Add(value);
            AutomationProperties.SetLabeledBy(value, caption);
            grid.Children.Add(group);
        }
        panel.Children.Add(grid);
    }

    private static StackPanel Section(Panel parent, string title, string? icon = null)
    {
        var panel = new StackPanel();
        var header = new DockPanel { Margin = new Thickness(0, 0, 0, 10) };
        if (icon != null)
        {
            var mark = DesktopArt.Icon(icon, Brush("Accent"), 20);
            mark.Margin = new Thickness(0, 0, 10, 0);
            header.Children.Add(mark);
        }
        var heading = Label(title, 17, true);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        header.Children.Add(heading);
        panel.Children.Add(header);
        parent.Children.Add(new Surface
        {
            Child = panel, Background = Brush("Panel"), BorderBrush = Brush("Line"),
            Padding = new Thickness(20, 17, 20, 17), Margin = new Thickness(0, 0, 0, 16)
        });
        return panel;
    }

    private FrameworkElement BuildShell()
    {
        var root = new DockPanel { Background = Brush("Canvas") };
        var rail = new DockPanel();
        var divider = new Border
        {
            Child = rail, Width = 204, Background = Brush("Rail"), BorderBrush = Brush("Line"),
            BorderThickness = new Thickness(0, 0, 1, 0), Padding = new Thickness(12, 22, 12, 16)
        };
        root.Children.Add(divider);
        var brand = new StackPanel
        {
            Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 0, 0, 30)
        };
        var title = Label("CompassLink", 20, true);
        title.Margin = new Thickness(9, 0, 0, 0);
        title.VerticalAlignment = VerticalAlignment.Center;
        brand.Children.Add(new DesktopArt.Logo());
        brand.Children.Add(title);
        DockPanel.SetDock(brand, Dock.Top);
        rail.Children.Add(brand);

        var footer = new StackPanel();
        DockPanel.SetDock(footer, Dock.Bottom);
        rail.Children.Add(footer);
        var receiverRow = new DockPanel { Margin = new Thickness(7, 15, 7, 14) };
        receiverLight.VerticalAlignment = VerticalAlignment.Center;
        receiverRow.Children.Add(receiverLight);
        status.Margin = new Thickness(9, 0, 0, 0);
        status.FontSize = 12;
        status.MaxHeight = 50;
        status.TextTrimming = TextTrimming.CharacterEllipsis;
        status.Foreground = Brush("Muted");
        AutomationProperties.SetLiveSetting(status, AutomationLiveSetting.Polite);
        receiverRow.Children.Add(status);
        footer.Children.Add(new Border { Background = Brush("Line"), Height = 1 });
        footer.Children.Add(receiverRow);
        var restart = ActionButton("Restart receiver", () => _ = Restart(), icon: "Refresh");
        restart.Margin = new Thickness(0);
        var restartContent = restart.Content;
        var compactRestart = DesktopArt.Icon("Refresh", Brush("Ink"), 17);
        footer.Children.Add(restart);

        var navigation = new StackPanel();
        rail.Children.Add(navigation);
        foreach (var (name, index) in pages.Select((name, index) => (name, index)))
        {
            var button = ActionButton(name, () => ShowPage(index));
            button.Padding = new Thickness(14, 11, 12, 11);
            button.Margin = new Thickness(0, 0, 0, 6);
            button.HorizontalContentAlignment = HorizontalAlignment.Left;
            var row = new StackPanel { Orientation = Orientation.Horizontal };
            var icon = DesktopArt.Icon(name, Brush("Muted"), 20, out var glyph);
            var label = Label(name, 14, true);
            label.VerticalAlignment = VerticalAlignment.Center;
            label.Margin = new Thickness(13, 0, 0, 0);
            row.Children.Add(icon);
            row.Children.Add(label);
            button.Content = row;
            navLabels.Add(label);
            navIcons.Add(glyph);
            AutomationProperties.SetName(button, name);
            nav.Add(button);
            navigation.Children.Add(button);
        }

        var body = new DockPanel { LastChildFill = true };
        var header = new DockPanel { Margin = new Thickness(28, 22, 28, 22) };
        var badge = new StackPanel
        {
            Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(12, 0, 0, 0)
        };
        phoneStatus.Margin = new Thickness(8, 0, 0, 0);
        phoneStatus.TextWrapping = TextWrapping.NoWrap;
        phoneStatus.TextTrimming = TextTrimming.CharacterEllipsis;
        phoneStatus.MaxWidth = 232;
        badge.Children.Add(phoneLight);
        badge.Children.Add(phoneStatus);
        DockPanel.SetDock(badge, Dock.Right);
        header.Children.Add(badge);
        AutomationProperties.SetHeadingLevel(pageTitle, AutomationHeadingLevel.Level1);
        header.Children.Add(pageTitle);
        DockPanel.SetDock(header, Dock.Top);
        body.Children.Add(header);
        body.Children.Add(scroll);
        root.Children.Add(body);
        root.SizeChanged += (_, _) =>
        {
            bool compact = root.ActualWidth < 925 || root.ActualHeight < 540;
            divider.Width = compact ? 70 : 204;
            var labels = compact ? Visibility.Collapsed : Visibility.Visible;
            title.Visibility = labels;
            footer.Visibility = root.ActualHeight < 515 ? Visibility.Collapsed : Visibility.Visible;
            status.Visibility = labels;
            receiverRow.HorizontalAlignment = compact ? HorizontalAlignment.Center : HorizontalAlignment.Left;
            restart.Content = compact ? compactRestart : restartContent;
            restart.Padding = compact ? new Thickness(8) : new Thickness(15, 8, 15, 8);
            restart.ToolTip = compact ? "Restart receiver" : null;
            for (int i = 0; i < nav.Count; i++)
            {
                navLabels[i].Visibility = labels;
                nav[i].Padding = compact ? new Thickness(10) : new Thickness(14, 11, 12, 11);
                nav[i].ToolTip = compact ? pages[i] : null;
                nav[i].HorizontalContentAlignment = compact ? HorizontalAlignment.Center : HorizontalAlignment.Left;
            }
            bool slim = root.ActualWidth < 610;
            badge.Visibility = slim ? Visibility.Collapsed : Visibility.Visible;
            header.Margin = slim ? new Thickness(16, 14, 16, 14) : new Thickness(28, 22, 28, 22);
            pageTitle.FontSize = slim ? 25 : 30;
            scroll.Padding = slim ? new Thickness(16, 0, 16, 10) : new Thickness(28, 0, 24, 14);
        };
        return root;
    }

    private void ShowPage(int index)
    {
        if (page == index && scroll.Content != null) return;
        motionView = null;
        shownPose = 0;
        page = index;
        for (int i = 0; i < nav.Count; i++)
        {
            bool selected = i == index;
            nav[i].Background = selected ? Brush("Selected") : Brushes.Transparent;
            nav[i].BorderBrush = selected ? Brush("SelectedLine") : Brushes.Transparent;
            nav[i].Foreground = Brush(selected ? "Ink" : "Muted");
            navIcons[i].Stroke = Brush(selected ? "Accent" : "Muted");
            AutomationProperties.SetItemStatus(nav[i], selected ? "Current page" : "");
        }
        pageTitle.Text = pages[index];
        var panel = new StackPanel { MaxWidth = 1420 };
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
        UpdatePresentation();
        Render();
        if (IsLoaded && SystemParameters.ClientAreaAnimation)
            panel.BeginAnimation(OpacityProperty, new DoubleAnimation(.55, 1, TimeSpan.FromMilliseconds(145))
                { FillBehavior = FillBehavior.Stop });
    }

    private void RenderShell()
    {
        status.Text = receiverStatus;
        status.ToolTip = receiverLight.ToolTip = receiverStatus;
        receiverLight.Fill = Brush(receiverStatus == "Receiver running" ? "Accent" : "Muted");
        bool connected = Active.Exists() || telemetry.Get("connected").On();
        bool animate = connected && WindowState != WindowState.Minimized && !closing &&
            SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        if (animate != phoneLight.HasAnimatedProperties)
        {
            phoneLight.BeginAnimation(OpacityProperty, animate
                ? new DoubleAnimation(1, .45, TimeSpan.FromSeconds(1.15))
                    { AutoReverse = true, RepeatBehavior = RepeatBehavior.Forever }
                : null);
        }
        phoneLight.Fill = Brush(connected ? "Accent" : "Muted");
        phoneStatus.Foreground = Brush(connected ? "Ink" : "Muted");
        phoneStatus.Text = Active.Exists() ? Phone + " connected" : connected ? "Phone connected" : "No phone connected";
        phoneStatus.ToolTip = Connection + Environment.NewLine + receiverStatus;
    }
}
