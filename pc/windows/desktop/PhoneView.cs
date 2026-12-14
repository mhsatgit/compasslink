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
    private readonly QuaternionRotation3D reference = new(Quaternion.Identity);
    private readonly AxisAngleRotation3D yaw = new(new Vector3D(0, 1, 0), -24);
    private readonly OrthographicCamera camera = new(new Point3D(0, 0, 6), new Vector3D(0, 0, -1),
        new Vector3D(0, 1, 0), 3.1);
    private readonly AxisAngleRotation3D pitch = new(new Vector3D(1, 0, 0), 65);
    private Point previous;

    internal PhoneView()
    {
        Height = 340;
        Background = Brushes.Transparent;
        ClipToBounds = true;
        Focusable = true;
        Cursor = Cursors.Hand;
        AutomationProperties.SetName(this, "3D phone preview. Drag or use arrow keys to orbit. Home resets.");
        var viewport = new Viewport3D { Camera = camera, IsHitTestVisible = false };
        var pose = new Transform3DGroup();
        pose.Children.Add(new RotateTransform3D(rotation));
        pose.Children.Add(new RotateTransform3D(reference));
        // Android Z points out of the display. Align it with world up before applying the camera orbit.
        pose.Children.Add(new RotateTransform3D(new AxisAngleRotation3D(new Vector3D(1, 0, 0), -90)));
        pose.Children.Add(new RotateTransform3D(pitch));
        pose.Children.Add(new RotateTransform3D(yaw));
        var view = new Model3DGroup { Transform = pose };
        view.Children.Add(Handset.Model);
        var scene = new Model3DGroup();
        scene.Children.Add(new AmbientLight(Color.FromRgb(145, 145, 149)));
        scene.Children.Add(new DirectionalLight(Colors.White, new Vector3D(-.5, -.85, -1.35)));
        scene.Children.Add(new DirectionalLight(Color.FromRgb(155, 155, 164), new Vector3D(.8, .25, .6)));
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

    internal void Reset()
    {
        reference.Quaternion = Quaternion.Identity;
        yaw.Angle = -24;
        pitch.Angle = 65;
    }

    internal void FaceCamera()
    {
        var current = rotation.Quaternion;
        current.Invert();
        reference.Quaternion = current;
        yaw.Angle = 0;
        pitch.Angle = 90;
    }

    private void Orbit(double horizontal, double vertical)
    {
        yaw.Angle = (yaw.Angle + horizontal) % 360;
        pitch.Angle = (pitch.Angle + vertical) % 360;
    }

    protected override void OnRenderSizeChanged(SizeChangedInfo info)
    {
        base.OnRenderSizeChanged(info);
        // WPF cameras specify horizontal width. Fit the handset's bounding sphere on both axes.
        camera.Width = 3.12 * Math.Max(1, ActualWidth / Math.Max(1, ActualHeight));
    }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        double cx = ActualWidth / 2, cy = ActualHeight / 2;
        double radius = Math.Min(cx, cy) * .9;
        if (radius < 1) return;
        var thin = new Pen((Brush)FindResource("Line"), 1);
        var edge = new Pen((Brush)FindResource("Outline"), 1);
        var accent = new Pen((Brush)FindResource("Accent"), 2);
        dc.PushTransform(new TranslateTransform(cx, cy));
        if (!SystemParameters.HighContrast)
            dc.DrawRectangle(new RadialGradientBrush(Color.FromArgb(66, 215, 43, 35), Colors.Transparent),
                null, new Rect(-cx, -cy, 2 * cx, 2 * cy));
        for (int i = -((int)cx / 20); i <= cx / 20; i++)
            for (int j = -((int)cy / 20); j <= cy / 20; j++)
                dc.DrawEllipse(thin.Brush, null, new Point(i * 20, j * 20), 1, 1);
        dc.DrawEllipse(null, thin, new Point(), radius, radius);
        dc.DrawEllipse(null, thin, new Point(), radius * .73, radius * .73);
        for (int i = 0; i < 120; i++)
        {
            dc.PushTransform(new RotateTransform(i * 3));
            dc.DrawLine(i % 30 == 0 ? accent : edge, new Point(0, -radius),
                new Point(0, -radius + (i % 10 == 0 ? 10 : 4)));
            dc.Pop();
        }
        dc.Pop();
    }
}
