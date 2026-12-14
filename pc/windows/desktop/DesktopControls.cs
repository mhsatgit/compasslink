using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace CompassLink;

// Opposite cut corners mirror the Android panels and controls.
public sealed class Surface : Border
{
    public double Cut { get; set; } = 11;

    protected override void OnRender(DrawingContext dc)
    {
        double right = ActualWidth - .5, bottom = ActualHeight - .5;
        if (right <= .5 || bottom <= .5) return;
        double cut = Math.Min(Cut, Math.Min(right, bottom) / 2);
        var shape = new StreamGeometry();
        using (var path = shape.Open())
        {
            path.BeginFigure(new Point(.5 + cut, .5), true, true);
            path.LineTo(new Point(right, .5), true, false);
            path.LineTo(new Point(right, bottom - cut), true, false);
            path.LineTo(new Point(right - cut, bottom), true, false);
            path.LineTo(new Point(.5, bottom), true, false);
            path.LineTo(new Point(.5, cut + .5), true, false);
        }
        shape.Freeze();
        dc.DrawGeometry(Background, new Pen(BorderBrush, 1), shape);
    }
}

// Each column keeps its controls and focus when stacked for a narrow window.
internal sealed class SplitPanel : Grid
{
    internal StackPanel Left { get; } = new();
    internal StackPanel Right { get; } = new();
    private readonly double breakpoint, ratio, gap;
    private bool? horizontal;

    internal SplitPanel(Panel parent, double ratio = 1, double breakpoint = 670, double gap = 16)
    {
        this.ratio = ratio;
        this.breakpoint = breakpoint;
        this.gap = gap;
        ColumnDefinitions.Add(new ColumnDefinition());
        ColumnDefinitions.Add(new ColumnDefinition());
        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        Children.Add(Left);
        Children.Add(Right);
        parent.Children.Add(this);
    }

    protected override Size MeasureOverride(Size available)
    {
        bool wide = available.Width >= breakpoint;
        if (horizontal != wide)
        {
            horizontal = wide;
            ColumnDefinitions[0].Width = new GridLength(ratio, GridUnitType.Star);
            ColumnDefinitions[1].Width = wide ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
            SetRow(Right, wide ? 0 : 1);
            SetColumn(Right, wide ? 1 : 0);
            Left.Margin = new Thickness(0, 0, wide ? gap : 0, 0);
        }
        return base.MeasureOverride(available);
    }
}

internal sealed class LevelBar : FrameworkElement
{
    private double? level;

    internal LevelBar() { Height = 12; }

    internal void Set(double? value)
    {
        if (level == value) return;
        level = value;
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc)
    {
        double mid = ActualWidth / 2;
        var track = (Brush)FindResource("Outline");
        var red = (Brush)FindResource("Accent");
        dc.DrawRectangle(track, null, new Rect(0, 5, ActualWidth, 2));
        for (int i = 1; i < 12; i++)
            dc.DrawRectangle(track, null, new Rect(i * ActualWidth / 12, 3, 1, 6));
        if (level is double value)
        {
            double end = mid + Math.Clamp(value, -1, 1) * Math.Max(0, mid - 4);
            dc.DrawLine(new Pen(red, 3), new Point(mid, 6), new Point(end, 6));
            dc.DrawEllipse(red, null, new Point(end, 6), 4, 4);
        }
        dc.DrawRectangle((Brush)FindResource("Muted"), null, new Rect(mid, 1, 1, 10));
    }
}
