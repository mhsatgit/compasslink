using System.Net;
using System.Net.Sockets;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;

if (args.Length != 1 || !int.TryParse(args[0], out var port) || port is < 1 or > 65535)
    return 2;

var adapter = await BluetoothAdapter.GetDefaultAsync();
if (adapter is null || !adapter.IsClassicSupported)
    return 3;

var service = await RfcommServiceProvider.CreateAsync(RfcommServiceId.FromUuid(
    Guid.Parse("114730fe-5a24-4b37-8f31-4511b6c30c99")));
using var listener = new StreamSocketListener();
listener.ConnectionReceived += Receive;
// CompassLink authenticates and encrypts the complete session with TLS over this stream.
await listener.BindServiceNameAsync(service.ServiceId.AsString(), SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication);
service.StartAdvertising(listener, true);
var mac = adapter.BluetoothAddress.ToString("X12");
Console.WriteLine("ready " + string.Join(":", Enumerable.Range(0, 6).Select(i => mac.Substring(i * 2, 2))));
while (await Console.In.ReadLineAsync() is { } command && command != "stop") {}
service.StopAdvertising();
return 0;

async void Receive(StreamSocketListener sender, StreamSocketListenerConnectionReceivedEventArgs args)
{
    using var bluetooth = args.Socket;
    using var peer = new TcpClient { NoDelay = true };
    try
    {
        await peer.ConnectAsync(IPAddress.Loopback, port);
        using var tunnel = peer.GetStream();
        using var reader = new DataReader(bluetooth.InputStream) { InputStreamOptions = InputStreamOptions.Partial };
        using var writer = new DataWriter(bluetooth.OutputStream);
        await Task.WhenAny(ReadBluetooth(), WriteBluetooth());

        async Task ReadBluetooth()
        {
            while (await reader.LoadAsync(4096) is var count && count > 0)
            {
                var data = new byte[count];
                reader.ReadBytes(data);
                await tunnel.WriteAsync(data);
            }
        }

        async Task WriteBluetooth()
        {
            var data = new byte[4096];
            while (await tunnel.ReadAsync(data) is var count && count > 0)
            {
                writer.WriteBytes(data.AsSpan(0, count).ToArray());
                await writer.StoreAsync();
            }
        }
    }
    catch (IOException) {}
    catch (SocketException) {}
    catch (ObjectDisposedException) {}
    catch (System.Runtime.InteropServices.COMException) {}
}
