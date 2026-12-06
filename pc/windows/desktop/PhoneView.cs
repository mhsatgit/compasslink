using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Media3D;

namespace CompassLink;

internal sealed class PhoneView : Grid
{
    private readonly QuaternionRotation3D rotation = new(Quaternion.Identity);
    private readonly AxisAngleRotation3D yaw = new(new Vector3D(0, 1, 0), -20);
    private readonly AxisAngleRotation3D pitch = new(new Vector3D(1, 0, 0), -16);
    private Point previous;

    internal PhoneView()
    {
        Height = 260;
        Background = new SolidColorBrush(Color.FromRgb(23, 23, 29));
        ClipToBounds = true;
        Focusable = true;
        Cursor = Cursors.Hand;
        AutomationProperties.SetName(this, "3D phone preview. Drag or use arrow keys to orbit. Home resets.");
        var viewport = new Viewport3D
        {
            Camera = new PerspectiveCamera(new Point3D(0, 0.6, 5.9), new Vector3D(0, -0.55, -5.9), new Vector3D(0, 1, 0), 39)
        };

        var handset = new Model3DGroup { Transform = new RotateTransform3D(rotation) };
        handset.Children.Add(Box(0, 0, 0, 1.2, 2.36, 0.17, "#A09CB1"));
        handset.Children.Add(Box(0, 0, 0.091, 1.145, 2.305, 0.025, "#232331"));
        handset.Children.Add(Box(0, 0.005, 0.107, 1.05, 2.12, 0.014, "#733343"));
        handset.Children.Add(Box(0, 0.15, 0.116, 0.84, 0.015, 0.009, "#E86D86"));
        handset.Children.Add(Box(0, 0.15, 0.116, 0.015, 0.84, 0.009, "#E86D86"));
        handset.Children.Add(Box(0, 0.15, 0.12, 0.15, 0.15, 0.009, "#FCC7D0"));
        handset.Children.Add(Box(0, 0.99, 0.118, 0.25, 0.03, 0.012, "#211A24"));
        handset.Children.Add(Box(-0.37, 0.89, -0.101, 0.24, 0.24, 0.055, "#292834"));
        handset.Children.Add(Box(-0.37, 0.89, -0.137, 0.13, 0.13, 0.028, "#44455D"));

        var natural = new Model3DGroup { Transform = new RotateTransform3D(new AxisAngleRotation3D(new Vector3D(1, 0, 0), -90)) };
        natural.Children.Add(handset);
        var orbit = new Transform3DGroup();
        orbit.Children.Add(new RotateTransform3D(yaw));
        orbit.Children.Add(new RotateTransform3D(pitch));
        var view = new Model3DGroup { Transform = orbit };
        view.Children.Add(natural);
        var scene = new Model3DGroup();
        scene.Children.Add(new AmbientLight(Color.FromRgb(178, 168, 188)));
        scene.Children.Add(new DirectionalLight(Colors.White, new Vector3D(-0.7, -0.9, -1.3)));
        scene.Children.Add(view);
        viewport.Children.Add(new ModelVisual3D { Content = scene });
        Children.Add(viewport);

        MouseLeftButtonDown += (_, e) =>
        {
            Focus();
            if (e.ClickCount == 2) Reset();
            previous = e.GetPosition(this);
            CaptureMouse();
        };
        MouseLeftButtonUp += (_, _) => ReleaseMouseCapture();
        MouseMove += (_, e) =>
        {
            if (!IsMouseCaptured || e.LeftButton != MouseButtonState.Pressed) return;
            var position = e.GetPosition(this);
            Orbit((position.X - previous.X) * 0.65, (position.Y - previous.Y) * 0.65);
            previous = position;
        };
        KeyDown += (_, e) =>
        {
            switch (e.Key)
            {
                case Key.Left: Orbit(-8, 0); break;
                case Key.Right: Orbit(8, 0); break;
                case Key.Up: Orbit(0, -8); break;
                case Key.Down: Orbit(0, 8); break;
                case Key.Home: Reset(); break;
                default: return;
            }
            e.Handled = true;
        };
    }

    internal void Update(double[] orientation)
    {
        if (orientation.Length != 4 || !orientation.All(double.IsFinite)) return;
        rotation.Quaternion = new Quaternion(orientation[0], orientation[1], orientation[2], orientation[3]);
    }

    internal void Reset() { yaw.Angle = -20; pitch.Angle = -16; }

    private void Orbit(double horizontal, double vertical)
    {
        yaw.Angle = (yaw.Angle + horizontal) % 360;
        pitch.Angle = Math.Clamp(pitch.Angle + vertical, -85, 85);
    }

    private static GeometryModel3D Box(double x, double y, double z, double width, double height, double depth, string hex)
    {
        double left = x - width / 2, right = x + width / 2;
        double bottom = y - height / 2, top = y + height / 2;
        double back = z - depth / 2, front = z + depth / 2;
        var mesh = new MeshGeometry3D();
        Point3D a = new(left, bottom, front), b = new(right, bottom, front), c = new(right, top, front), d = new(left, top, front);
        Point3D e = new(left, bottom, back), f = new(right, bottom, back), g = new(right, top, back), h = new(left, top, back);
        Add(a, b, c, d); Add(f, e, h, g); Add(b, f, g, c);
        Add(e, a, d, h); Add(d, c, g, h); Add(e, f, b, a);
        mesh.Freeze();
        var material = new DiffuseMaterial(new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex)));
        material.Freeze();
        return new GeometryModel3D(mesh, material);

        void Add(Point3D first, Point3D second, Point3D third, Point3D fourth)
        {
            int index = mesh.Positions.Count;
            foreach (var point in new[] { first, second, third, fourth }) mesh.Positions.Add(point);
            foreach (int offset in new[] { 0, 1, 2, 0, 2, 3 }) mesh.TriangleIndices.Add(index + offset);
        }
    }
}
