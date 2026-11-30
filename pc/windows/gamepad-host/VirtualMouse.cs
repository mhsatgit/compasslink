using System.Buffers.Binary;
using System.Diagnostics;
using HIDMaestro;

namespace CompassLink;

internal sealed class VirtualMouse(HMController controller) : IDisposable
{
    private const uint MouseDevice = 0;
    private const string HardwareId = "VID_FFFF&PID_434D";

    internal static VirtualMouse Create(HMContext context)
    {
        if (!context.IsDriverInstalled)
            throw new InvalidOperationException("The signed USB/IP driver is unavailable. Run the approved driver setup.");

        var profile = new HMProfileBuilder()
            .Id("compasslink-mouse")
            .Name("CompassLink Virtual Mouse")
            .ManufacturerString("CompassLink")
            .ProductString("CompassLink Virtual Mouse")
            .Type("mouse")
            .Connection("usb")
            .Vid(0xFFFF).Pid(0x434D)
            .FromDescriptorBuilder(new HidDescriptorBuilder().Mouse(buttons: 3, absolute: false, wheel: true, pan: false))
            .Build();
        return new VirtualMouse(context.CreateController(profile, "compasslink-mouse"));
    }

    internal async Task WaitForDevice(CancellationToken stop)
    {
        var timeout = Stopwatch.StartNew();
        while (timeout.Elapsed < TimeSpan.FromSeconds(3))
        {
            if (VirtualKeyboard.EnumeratedDevices(MouseDevice, HardwareId).Length != 0)
            {
                Clear();
                return;
            }
            await Task.Delay(30, stop);
        }
        throw new TimeoutException("Windows Raw Input did not enumerate the CompassLink mouse.");
    }

    internal void Submit(ReadOnlySpan<byte> report)
    {
        byte buttons = report[0];
        int x = BinaryPrimitives.ReadInt16LittleEndian(report[1..]);
        int y = BinaryPrimitives.ReadInt16LittleEndian(report[3..]);
        int wheel = unchecked((sbyte)report[5]);
        if ((buttons & ~7) != 0 || Math.Abs(x) > 512 || Math.Abs(y) > 512 || Math.Abs(wheel) > 8)
            throw new InvalidDataException("Invalid virtual mouse report.");

        var state = new HMMouseState { Buttons = (HMMouseButtons)buttons, X = x, Y = y, Wheel = wheel };
        controller.SubmitMouse(in state);
    }

    internal void Clear()
    {
        var neutral = new HMMouseState();
        controller.SubmitMouse(in neutral);
    }

    public void Dispose()
    {
        try { Clear(); }
        finally { controller.Dispose(); }
    }
}
