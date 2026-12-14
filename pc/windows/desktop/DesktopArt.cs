using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Shapes;

namespace CompassLink;

internal static class DesktopArt
{
    internal static FrameworkElement Icon(string key, Brush brush, double size = 20) =>
        Icon(key, brush, size, out _);

    internal static FrameworkElement Icon(string key, Brush brush, double size, out Path glyph)
    {
        var shape = key switch
        {
            "Overview" => "M3,3H10V10H3Z M14,3H21V10H14Z M3,14H10V21H3Z M14,14H21V21H14Z",
            "Devices" => "M11,17H4Q2,17 2,15V5Q2,3 4,3H19Q21,3 21,5V7 M9,17V21 M6,21H11 M14,10Q14,9 15,9H21Q22,9 22,10V21Q22,22 21,22H15Q14,22 14,21Z M17.5,19H18.5",
            "Motion" => "M1,12H6L9,3L14,21L17,12H23",
            "Controller" => "M7,6H17C20,6 21,9 22,16C22.4,20 20,21 17,18L15,16H9L7,18C4,21 1.6,20 2,16C3,9 4,6 7,6Z M5,11H10 M7.5,8.5V13.5 M15.5,12H16 M18,10H18.5",
            "Settings" => "M3,5H12 M17,5H21 M3,12H6 M11,12H21 M3,19H14 M19,19H21 M12,3H17V7H12Z M6,10H11V14H6Z M14,17H19V21H14Z",
            "Phone" => "M7,2H17Q19,2 19,4V20Q19,22 17,22H7Q5,22 5,20V4Q5,2 7,2Z M10,18.5H14",
            "Keyboard" => "M2,5H22V19H2Z M5,9H6 M9,9H10 M13,9H14 M17,9H18 M5,12H6 M9,12H10 M13,12H14 M17,12H18 M8,15H16",
            "Refresh" => "M4,11A8,8 0 1,1 6,17 M4,4V11H11",
            "History" => "M4,11A8,8 0 1,1 6,17 M4,5V11H9 M12,7V12L15,14",
            "Plus" => "M12,4V20 M4,12H20",
            "Network" => "M2,9Q12,0 22,9 M5,13Q12,6 19,13 M8,16Q12,12 16,16 M11.5,19.5H12.5",
            "Scan" => "M3,9V3H9 M15,3H21V9 M3,15V21H9 M15,21H21V15 M7,7H10V10H7Z M14,7H17V10H14Z M7,14H10V17H7Z M14,14V17H17",
            "Arrow" => "M4,12H20 M13,5L20,12L13,19",
            "Usb" => "M12,2V18 M9,5L12,2L15,5 M12,15L6,11V8 M12,12L18,9V6 M10,20A2,2 0 1 1 14,20A2,2 0 1 1 10,20",
            _ => "M12,2A10,10 0 1 1 11.99,2 M12,11V17 M12,7V7.5"
        };
        var canvas = new Canvas { Width = 24, Height = 24 };
        glyph = new Path
        {
            Data = Geometry.Parse(shape), Stroke = brush, StrokeThickness = 1.75,
            StrokeLineJoin = PenLineJoin.Round, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round
        };
        canvas.Children.Add(glyph);
        return new Viewbox { Width = size, Height = size, Child = canvas };
    }

    internal static void Needle(DrawingContext dc, Brush red, Brush white)
    {
        dc.DrawGeometry(red, null, Geometry.Parse("M 10,-14 L 4,4 L -4,-4 Z"));
        dc.DrawGeometry(white, null, Geometry.Parse("M -10,14 L -4,-4 L 4,4 Z"));
    }

    internal sealed class Logo : FrameworkElement
    {
        internal Logo() { Width = Height = 36; }
        protected override void OnRender(DrawingContext dc)
        {
            dc.PushTransform(new TranslateTransform(18, 18));
            var accent = (Brush)FindResource("Accent");
            var ink = (Brush)FindResource("Ink");
            dc.DrawEllipse(null, new Pen((Brush)FindResource("Outline"), 1.5), new Point(), 16, 16);
            dc.DrawGeometry(null, new Pen(accent, 2), Geometry.Parse("M -16,0 A16,16 0 0,1 0,-16"));
            Needle(dc, accent, ink);
            dc.Pop();
        }
    }

    // A scalable illustration for the connection panel, independent of the motion model.
    internal sealed class LinkIllustration : FrameworkElement
    {
        internal LinkIllustration() { Width = 236; Height = 142; }
        protected override void OnRender(DrawingContext dc)
        {
            var accent = (Brush)FindResource("Accent");
            var edge = new Pen((Brush)FindResource("Muted"), 1.7);
            var line = new Pen((Brush)FindResource("Outline"), 1);
            var panel = (Brush)FindResource("Panel");
            var glass = (Brush)FindResource("Canvas");
            for (int i = 0; i < 20; ++i)
                for (int j = 0; j < 12; ++j)
                    dc.DrawEllipse(line.Brush, null, new Point(4 + i * 12, 4 + j * 12), .85, .85);
            dc.DrawRoundedRectangle(panel, edge, new Rect(17, 20, 166, 100), 7, 7);
            dc.DrawRoundedRectangle(glass, line, new Rect(23, 26, 154, 88), 3, 3);
            dc.DrawGeometry(panel, edge, Geometry.Parse("M 6,120 H194 L186,127 H14 Z"));
            dc.DrawLine(line, new Point(26, 69), new Point(173, 69));
            dc.DrawGeometry(null, new Pen(accent, 2.5) { LineJoin = PenLineJoin.Round },
                Geometry.Parse("M 35,69 H56 L63,61 L71,80 L84,42 L96,94 L105,64 L113,72 L120,69 H160"));
            dc.DrawRoundedRectangle(glass, edge, new Rect(154, 37, 56, 99), 9, 9);
            dc.DrawRoundedRectangle(panel, line, new Rect(158, 41, 48, 91), 6, 6);
            dc.DrawLine(line, new Point(176, 46), new Point(188, 46));
            dc.PushTransform(new TranslateTransform(182, 86));
            dc.DrawEllipse(null, line, new Point(), 19, 19);
            Needle(dc, accent, (Brush)FindResource("Ink"));
            dc.Pop();
        }
    }
}
