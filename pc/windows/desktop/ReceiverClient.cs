using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Text.Json;

namespace CompassLink;

internal sealed class ReceiverClient
{
    private const int MaxResponse = 512 * 1024;
    private readonly ConcurrentDictionary<int, TaskCompletionSource<JsonElement>> pending = new();
    private readonly SemaphoreSlim writes = new(1);
    private readonly TaskCompletionSource ready = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly Process process;
    private readonly Task monitor;
    private int sequence;
    private volatile bool stopping;
    internal sealed record Pose(long Sequence, double[] Orientation);
    private Pose? latest;
    internal Pose? TakePose() => Interlocked.Exchange(ref latest, null);

    internal event Action<string>? Exited;
    internal bool Ready => ready.Task.IsCompletedSuccessfully && !stopping && !monitor.IsCompleted;
    internal Task WaitUntilReady() => ready.Task.WaitAsync(TimeSpan.FromSeconds(35));

    internal ReceiverClient()
    {
        string root = AppContext.BaseDirectory;
        var info = new ProcessStartInfo(Path.Combine(root, "runtime", "node.exe"))
        {
            WorkingDirectory = Path.Combine(root, "app"),
            UseShellExecute = false, CreateNoWindow = true,
            RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
            StandardInputEncoding = new UTF8Encoding(false),
            StandardOutputEncoding = new UTF8Encoding(false),
            StandardErrorEncoding = new UTF8Encoding(false)
        };
        info.ArgumentList.Add("pc/desktop-runtime.js");
        info.Environment.Remove("NODE_OPTIONS");
        info.Environment.Remove("NODE_PATH");
        process = Process.Start(info) ?? throw new IOException("Windows could not start the bundled receiver.");
        monitor = Monitor();
    }

    internal async Task<JsonElement> Send(string method, object? args = null)
    {
        if (!Ready) throw new IOException("The receiver is offline. Choose Restart receiver.");
        int id = Interlocked.Increment(ref sequence);
        var completion = new TaskCompletionSource<JsonElement>(TaskCreationOptions.RunContinuationsAsynchronously);
        pending.TryAdd(id, completion);
        try
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(16));
            await Write(id, method, args, timeout.Token);
            return await completion.Task.WaitAsync(timeout.Token);
        }
        catch (OperationCanceledException)
        {
            throw new TimeoutException("The receiver did not respond. Check its status or restart it.");
        }
        finally { pending.TryRemove(id, out _); }
    }

    private async Task Write(int id, string method, object? args, CancellationToken stop)
    {
        string line = JsonSerializer.Serialize(new { version = 1, id, method, args = args ?? new { } });
        if (Encoding.UTF8.GetByteCount(line) > 8192) throw new IOException("The receiver request is too large.");
        await writes.WaitAsync(stop);
        try
        {
            await process.StandardInput.WriteLineAsync(line.AsMemory(), stop);
            await process.StandardInput.FlushAsync(stop);
        }
        finally { writes.Release(); }
    }

    private async Task Monitor()
    {
        var stderr = DrainErrors();
        string reason = "The receiver stopped unexpectedly. Choose Restart receiver.";
        try
        {
            var buffer = new char[8192];
            var line = new StringBuilder();
            int count;
            while ((count = await process.StandardOutput.ReadAsync(buffer.AsMemory()).ConfigureAwait(false)) != 0)
            {
                for (int i = 0; i < count; i++)
                {
                    if (buffer[i] != '\n')
                    {
                        if (line.Length >= MaxResponse) throw new IOException("Oversized receiver response.");
                        line.Append(buffer[i]);
                        continue;
                    }
                    using var frame = JsonDocument.Parse(line.ToString());
                    line.Clear();
                    var message = frame.RootElement;
                    if (message.Get("version").Text() != "1") throw new IOException("Receiver protocol mismatch.");
                    if (message.Get("event").Text() == "ready") ready.TrySetResult();
                    else if (message.Get("event").Text() == "pose")
                    {
                        var q = message.Get("q");
                        if (q.ValueKind == JsonValueKind.Array && q.GetArrayLength() == 4 &&
                            message.Get("sequence").TryGetInt64(out var sample) &&
                            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - message.Get("receivedAt").Number() <= 2000)
                            Interlocked.Exchange(ref latest, new Pose(sample, [q[0].Number(), q[1].Number(), q[2].Number(), q[3].Number()]));
                    }
                    else if (message.Get("event").Text() == "failure")
                        throw new IOException(message.Get("error").Text("Receiver startup failed."));
                    else if (message.Get("id") is { ValueKind: JsonValueKind.Number } idValue &&
                             idValue.TryGetInt32(out var id) && pending.TryGetValue(id, out var reply))
                    {
                        if (message.Get("error").ValueKind == JsonValueKind.String)
                            reply.TrySetException(new IOException(message.Get("error").Text()));
                        else reply.TrySetResult(message.Get("result").Clone());
                    }
                }
            }
        }
        catch (Exception error) { reason = error.Message; }
        finally
        {
            if (!stopping)
            {
                Log.Write(reason);
                ready.TrySetException(new IOException(reason));
                Exited?.Invoke(reason);
            }
            foreach (var reply in pending.Values) reply.TrySetException(new IOException(reason));
            try { process.StandardInput.Close(); } catch (IOException) { }
            try { await process.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(10)).ConfigureAwait(false); }
            catch (TimeoutException) when (!process.HasExited)
            {
                process.Kill(entireProcessTree: true);
                await process.WaitForExitAsync().ConfigureAwait(false);
            }
            await stderr.ConfigureAwait(false);
        }
    }

    private async Task DrainErrors()
    {
        var buffer = new char[1024];
        int count;
        while ((count = await process.StandardError.ReadAsync(buffer.AsMemory()).ConfigureAwait(false)) != 0)
            Log.Write(new string(buffer, 0, count));
    }

    internal async Task Stop()
    {
        stopping = true;
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(2));
        if (!process.HasExited)
        {
            try { await Write(Interlocked.Increment(ref sequence), "shutdown", null, timeout.Token); }
            catch (Exception error) when (error is IOException or OperationCanceledException or InvalidOperationException)
            {
                Log.Write(error.Message);
            }
        }
        try { await monitor.WaitAsync(TimeSpan.FromSeconds(13)); }
        catch (TimeoutException)
        {
            if (!process.HasExited) process.Kill(entireProcessTree: true);
            await monitor;
        }
        finally { process.Dispose(); }
    }
}

internal static class JsonFields
{
    internal static JsonElement Get(this JsonElement node, string name) =>
        node.ValueKind == JsonValueKind.Object && node.TryGetProperty(name, out var value) ? value : default;

    internal static string Text(this JsonElement node, string fallback = "") => node.ValueKind switch
    {
        JsonValueKind.Undefined or JsonValueKind.Null => fallback,
        JsonValueKind.String => node.GetString() ?? fallback,
        _ => node.GetRawText()
    };

    internal static bool On(this JsonElement node) => node.ValueKind == JsonValueKind.True;

    internal static double Number(this JsonElement node) =>
        node.ValueKind == JsonValueKind.Number && node.TryGetDouble(out double value) ? value : double.NaN;

    internal static IEnumerable<JsonElement> Items(this JsonElement node) =>
        node.ValueKind == JsonValueKind.Array ? node.EnumerateArray() : [];

    internal static bool Exists(this JsonElement node) =>
        node.ValueKind is not (JsonValueKind.Null or JsonValueKind.Undefined);
}

internal static class Log
{
    private static readonly object Gate = new();
    internal static string DirectoryPath { get; } = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CompassLink");
    internal static string FilePath => Path.Combine(DirectoryPath, "CompassLink.log");

    internal static void Write(string message)
    {
        lock (Gate)
        {
            try
            {
                Directory.CreateDirectory(DirectoryPath);
                if (new FileInfo(FilePath).Exists && new FileInfo(FilePath).Length > 512 * 1024)
                    File.Move(FilePath, FilePath + ".old", overwrite: true);
                File.AppendAllText(FilePath, $"[{DateTimeOffset.Now:G}] {message.Trim()}{Environment.NewLine}");
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        }
    }
}
