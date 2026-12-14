using System.Globalization;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Media.Media3D;

namespace CompassLink;

// Static geometry and artwork are shared across visits to the Motion page.
// Only the parent transform changes as new phone readings arrive.
internal static class Handset
{
    internal static readonly Model3DGroup Model = Build();

    private static Model3DGroup Build()
    {
        var phone = new Model3DGroup();
        var frame = Finish("#66676D", 84);
        var polished = Finish("#B8BAC2", 120);
        var glass = Finish("#0C0D10", 45);
        var lens = Finish("#1B2636", 125);
        var red = Finish("#E82B20", 52);
        void Part(double w, double h, double r, double depth, double x, double y, double z, Material material)
            => phone.Children.Add(Solid(w, h, r, depth, x, y, z, material));

        Part(1.31, 2.64, .19, .142, 0, 0, 0, frame);
        Part(1.30, 2.63, .185, .16, 0, 0, 0, polished);
        Part(1.277, 2.609, .177, .171, 0, 0, 0, glass);
        Part(1.249, 2.58, .17, .012, 0, 0, -.086, Finish("#292A2F", 20));
        Part(.032, .27, .014, .055, .661, .19, 0, red);
        Part(.032, .43, .014, .055, -.661, .46, 0, polished);
        Part(.32, .019, .009, .008, 0, 1.281, .088, glass);

        var screen = new ImageBrush(ScreenArt()) { Stretch = Stretch.Fill };
        screen.Freeze();
        Part(1.202, 2.526, .146, .003, 0, 0, .088, new EmissiveMaterial(screen));

        // Rear camera island, inset lens rings, flash and glass reflections.
        Part(.58, .75, .145, .065, -.252, .812, -.122, frame);
        Part(.55, .72, .13, .022, -.252, .812, -.16, glass);
        foreach (var (x, y) in new[] { (-.37, .977), (-.37, .65), (-.136, .816) })
        {
            Part(.231, .231, .115, .026, x, y, -.18, polished);
            Part(.206, .206, .103, .016, x, y, -.199, glass);
            Part(.133, .133, .066, .012, x, y, -.212, lens);
            Part(.078, .078, .039, .009, x, y, -.221, glass);
            Part(.029, .029, .014, .005, x + .026, y + .026, -.228, polished);
        }
        Part(.084, .084, .042, .015, -.136, 1.062, -.178, Finish("#F4E9C5", 10));
        phone.Freeze();
        return phone;
    }

    private static Material Finish(string color, byte shine)
    {
        var materials = new MaterialGroup();
        materials.Children.Add(new DiffuseMaterial(Ink(color)));
        materials.Children.Add(new SpecularMaterial(new SolidColorBrush(Color.FromRgb(shine, shine, shine)), 35));
        return materials;
    }

    // Separate front, rear and edge vertices keep the display flat and the edge highlights smooth.
    private static GeometryModel3D Solid(double width, double height, double r, double depth,
        double x, double y, double z, Material material)
    {
        var mesh = new MeshGeometry3D();
        var outline = new List<Point>();
        for (int corner = 0; corner < 4; corner++)
        {
            double cx = (corner is 0 or 3 ? 1 : -1) * (width / 2 - r);
            double cy = (corner < 2 ? 1 : -1) * (height / 2 - r);
            for (int step = 0; step <= 8; step++)
            {
                double angle = (corner + step / 8.0) * Math.PI / 2;
                var point = new Point(cx + r * Math.Cos(angle), cy + r * Math.Sin(angle));
                if (outline.Count == 0 || (point - outline[^1]).Length > 1e-7) outline.Add(point);
            }
        }
        if ((outline[0] - outline[^1]).Length < 1e-7) outline.RemoveAt(outline.Count - 1);
        int count = outline.Count;
        void Vertex(Point p, int side)
        {
            mesh.Positions.Add(new Point3D(x + p.X, y + p.Y, z + side * depth / 2));
            mesh.TextureCoordinates.Add(new Point(.5 + p.X / width, .5 - p.Y / height));
        }
        void Triangle(int a, int b, int c)
        {
            mesh.TriangleIndices.Add(a);
            mesh.TriangleIndices.Add(b);
            mesh.TriangleIndices.Add(c);
        }
        foreach (int side in new[] { 1, -1 })
        {
            int start = mesh.Positions.Count;
            Vertex(new Point(), side);
            foreach (var p in outline) Vertex(p, side);
            for (int i = 0; i < count; i++)
            {
                int a = start + 1 + i, b = start + 1 + (i + 1) % count;
                if (side > 0) Triangle(start, a, b);
                else Triangle(start, b, a);
            }
        }
        int edge = mesh.Positions.Count;
        foreach (var p in outline) { Vertex(p, -1); Vertex(p, 1); }
        for (int i = 0; i < count; i++)
        {
            int a = edge + i * 2, b = edge + ((i + 1) % count) * 2;
            Triangle(a, b, b + 1);
            Triangle(a, b + 1, a + 1);
        }
        return new GeometryModel3D(mesh, material);
    }

    private static SolidColorBrush Ink(string hex) => new((Color)ColorConverter.ConvertFromString(hex));

    private static BitmapSource ScreenArt()
    {
        const int w = 400, h = 840;
        var visual = new DrawingVisual();
        var red = Ink("#FF3327");
        var line = new Pen(Ink("#4D4545"), 2);
        var bright = new Pen(red, 4);
        using (var dc = visual.RenderOpen())
        {
            dc.DrawRectangle(new LinearGradientBrush(Color.FromRgb(44, 12, 12), Color.FromRgb(7, 7, 9), 73),
                null, new Rect(0, 0, w, h));
            dc.DrawEllipse(Brushes.Black, new Pen(Ink("#383539"), 2), new Point(200, 28), 12, 12);
            var title = new FormattedText("CompassLink", CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface("Segoe UI Semibold"), 38, Brushes.White, 1);
            dc.DrawText(title, new Point(200 - title.Width / 2, 109));
            dc.PushTransform(new TranslateTransform(200, 405));
            dc.DrawEllipse(Ink("#0C0C0F"), line, new Point(), 174, 174);
            dc.DrawEllipse(null, line, new Point(), 119, 119);
            dc.DrawGeometry(null, new Pen(red, 5), Geometry.Parse("M-87,-151 A174,174 0 0,1 87,-151"));
            var major = new Pen(Brushes.White, 4);
            for (int i = 0; i < 72; i++)
            {
                dc.PushTransform(new RotateTransform(i * 5));
                dc.DrawLine(i == 0 ? bright : i % 9 == 0 ? major : line,
                    new Point(0, -157), new Point(0, i % 9 == 0 ? -134 : -146));
                dc.Pop();
            }
            dc.PushTransform(new ScaleTransform(6, 6));
            DesktopArt.Needle(dc, red, Brushes.White);
            dc.Pop();
            dc.Pop();
            dc.DrawLine(line, new Point(46, 686), new Point(354, 686));
            dc.DrawGeometry(null, bright, Geometry.Parse("M46,686 H109 L122,673 L137,704 L159,641 L185,730 L210,669 L225,692 L237,686 H354"));
            dc.DrawRoundedRectangle(Brushes.White, null, new Rect(135, 811, 130, 6), 3, 3);
        }
        var bitmap = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
        bitmap.Render(visual);
        bitmap.Freeze();
        return bitmap;
    }
}
