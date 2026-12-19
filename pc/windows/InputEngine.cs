using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Threading;

namespace CompassLink
{
    public sealed class InputEngine
    {
        private const uint Keyboard = 1;
        private const uint KeyUp = 2;
        private const uint ExtendedKey = 1;
        private const uint ScanCodeKey = 8;
        private const uint VirtualKeyToExtendedScanCode = 4;
        private const uint Move = 0x0001;
        private const uint MoveNoCoalesce = 0x2000;
        private const uint Wheel = 0x0800;
        private const int LeaseMs = 3000;
        private const ushort CapsLock = 0x14;
        private static readonly UIntPtr EventTag = new UIntPtr(0x434C4E4B);
        private static readonly int InputSize = Marshal.SizeOf(typeof(Input));
        private static readonly Dictionary<string, ushort> Keys = new Dictionary<string, ushort>
        {
            { "BACKSPACE", 0x08 }, { "TAB", 0x09 }, { "ENTER", 0x0D },
            { "SHIFT", 0x10 }, { "CTRL", 0x11 }, { "ALT", 0x12 }, { "CAPSLOCK", CapsLock }, { "ESCAPE", 0x1B },
            { "SPACE", 0x20 }, { "PAGEUP", 0x21 }, { "PAGEDOWN", 0x22 },
            { "END", 0x23 }, { "HOME", 0x24 }, { "LEFT", 0x25 }, { "UP", 0x26 },
            { "RIGHT", 0x27 }, { "DOWN", 0x28 }, { "INSERT", 0x2D }, { "DELETE", 0x2E },
            { "SEMICOLON", 0xBA }, { "EQUALS", 0xBB }, { "COMMA", 0xBC },
            { "MINUS", 0xBD }, { "PERIOD", 0xBE }, { "SLASH", 0xBF }, { "BACKTICK", 0xC0 },
            { "LEFTBRACKET", 0xDB }, { "BACKSLASH", 0xDC }, { "RIGHTBRACKET", 0xDD },
            { "QUOTE", 0xDE }
        };
        private static readonly Dictionary<string, uint> MouseButtons = new Dictionary<string, uint>
        {
            { "LEFT", 0x0002 }, { "RIGHT", 0x0008 }, { "MIDDLE", 0x0020 }
        };

        private readonly object gate = new object();
        private readonly Dictionary<ushort, KeyboardInput> held = new Dictionary<ushort, KeyboardInput>();
        private readonly HashSet<uint> heldMouse = new HashSet<uint>();
        private readonly Stopwatch clock = Stopwatch.StartNew();
        private NamedPipeClientStream keyboard;
        private StreamReader keyboardReplies;
        private bool hidMouse;
        private bool hidReleasePending;
        private byte hidButtons;
        private readonly byte[] mouseReport = new byte[7] { 6, 0, 0, 0, 0, 0, 0 };
        private readonly byte[] keyReport = new byte[2];
        private long deadline;
        private bool faulted;

        public static int Main()
        {
            return new InputEngine().Serve();
        }

        private int Serve()
        {
            try
            {
                using (var watchdog = new Timer(CheckLease, null, 200, 200))
                {
                    Console.WriteLine("ready");
                    string line;
                    while ((line = Console.ReadLine()) != null && line != "quit")
                    {
                        lock (gate)
                        {
                            if (faulted) break;
                            Apply(line);
                            if (faulted) break;
                        }
                    }
                }
            }
            catch (Exception error)
            {
                lock (gate) Fault(error.Message);
            }
            finally
            {
                // EOF also covers an unexpected exit of the parent process.
                for (int attempt = 0; attempt < 15; attempt++)
                {
                    lock (gate)
                    {
                        ReleaseAll();
                        if (!AnyHeld) break;
                    }
                    Thread.Sleep(100);
                }
                lock (gate)
                {
                    if (AnyHeld) Fault("Windows rejected input release");
                    CloseKeyboard();
                }
            }
            // A delivery fault is reported separately. The exit code confirms whether
            // held input was actually released before the next session can start.
            return AnyHeld ? 1 : 0;
        }

        private void Apply(string line)
        {
            if (line == "alive" || line == "arm")
            {
                if (deadline != 0 && clock.ElapsedMilliseconds >= deadline)
                {
                    Fault("Keyboard input lease expired");
                    return;
                }
                if (deadline == 0 && keyboard == null) OpenKeyboard();
                if (keyboard != null) keyboard.WriteByte(3);
                deadline = clock.ElapsedMilliseconds + LeaseMs;
                if (line == "arm") Console.WriteLine("armed");
                return;
            }
            if (line == "reset" || line == "reset-for-switch")
            {
                deadline = 0;
                ReleaseAll();
                if (AnyHeld) Fault("Windows rejected input release");
                else if (!faulted && line == "reset-for-switch") Console.WriteLine("switch-reset");
                return;
            }

            if (deadline == 0 || clock.ElapsedMilliseconds >= deadline)
            {
                Fault("Keyboard input lease expired");
                return;
            }

            // The high-frequency movement path need not allocate an array and
            // three strings for every sample. Keep strict field boundaries.
            if (line.StartsWith("move ", StringComparison.Ordinal))
            {
                int x, y;
                int separator = line.IndexOf(' ', 5);
                if (separator < 0 || !TryDelta(line, 5, separator, 512, out x) ||
                    !TryDelta(line, separator + 1, line.Length, 512, out y))
                    Fault("Invalid Windows input command");
                else if (hidMouse) SubmitHidMouse(x, y, 0);
                else if (!SendMouse(Move | MoveNoCoalesce, x, y, 0)) SendFailure();
                return;
            }
            if (line.StartsWith("wheel ", StringComparison.Ordinal))
            {
                int ticks;
                if (!TryDelta(line, 6, line.Length, 8, out ticks)) Fault("Invalid Windows input command");
                else if (hidMouse) SubmitHidMouse(0, 0, ticks);
                else if (!SendMouse(Wheel, 0, 0, unchecked((uint)(ticks * 120)))) SendFailure();
                return;
            }
            var parts = line.Split(' ');
            ushort key;
            uint button;
            if (parts.Length == 2 && (parts[0] == "down" || parts[0] == "up") &&
                TryKey(parts[1], out key))
            {
                bool down = parts[0] == "down";
                if (key == CapsLock)
                {
                    // Windows owns the toggle state. The hardware key must return to neutral immediately.
                    if (down)
                    {
                        SetKey(key, true);
                        SetKey(key, false);
                    }
                }
                else SetKey(key, down);
            }
            else if (parts.Length == 2 && (parts[0] == "mouse-down" || parts[0] == "mouse-up") &&
                MouseButtons.TryGetValue(parts[1], out button))
            {
                SetMouse(button, parts[0] == "mouse-down");
            }
            else Fault("Invalid Windows input command");
        }

        private bool AnyHeld { get { return held.Count != 0 || heldMouse.Count != 0 || hidReleasePending; } }

        private static bool TryKey(string name, out ushort key)
        {
            if (Keys.TryGetValue(name, out key)) return true;
            if (name.Length == 1 && ((name[0] >= 'A' && name[0] <= 'Z') ||
                (name[0] >= '0' && name[0] <= '9')))
            {
                key = name[0];
                return true;
            }
            int index;
            if (name.Length >= 2 && name.Length <= 3 && name[0] == 'F' &&
                int.TryParse(name.Substring(1), NumberStyles.None, CultureInfo.InvariantCulture, out index) &&
                index >= 1 && index <= 12 && name == "F" + index.ToString(CultureInfo.InvariantCulture))
            {
                key = (ushort)(0x70 + index - 1);
                return true;
            }
            return false;
        }

        private static bool TryDelta(string line, int start, int end, int max, out int result)
        {
            result = 0;
            if (start >= end) return false;
            bool negative = line[start] == '-';
            if (negative || line[start] == '+') start++;
            if (start == end) return false;
            for (int i = start; i < end; i++)
            {
                int digit = line[i] - '0';
                if (digit < 0 || digit > 9) return false;
                result = result * 10 + digit;
                if (result > max) return false;
            }
            if (negative) result = -result;
            return true;
        }

        private void SetKey(ushort key, bool down)
        {
            if (keyboard != null)
            {
                keyReport[0] = (byte)(down ? 1 : 2);
                keyReport[1] = (byte)key;
                if (down) hidReleasePending = true;
                keyboard.Write(keyReport, 0, keyReport.Length);
                return;
            }
            KeyboardInput stroke;
            if (held.TryGetValue(key, out stroke) == down) return;
            if (down) stroke = ResolveKey(key);
            if (!SendKey(stroke, down))
            {
                SendFailure();
                return;
            }
            if (down) held.Add(key, stroke);
            else held.Remove(key);
        }

        private void SetMouse(uint button, bool down)
        {
            if (hidMouse)
            {
                byte mask = button == MouseButtons["LEFT"] ? (byte)1 :
                    button == MouseButtons["RIGHT"] ? (byte)2 : (byte)4;
                byte next = (byte)(down ? hidButtons | mask : hidButtons & ~mask);
                if (next != hidButtons)
                {
                    hidButtons = next;
                    if (down) hidReleasePending = true;
                    SubmitHidMouse(0, 0, 0);
                }
                return;
            }
            if (heldMouse.Contains(button) == down) return;
            if (!SendMouse(down ? button : button << 1, 0, 0, 0))
            {
                SendFailure();
                return;
            }
            if (down) heldMouse.Add(button);
            else heldMouse.Remove(button);
        }

        private void SubmitHidMouse(int x, int y, int wheel)
        {
            mouseReport[1] = hidButtons;
            mouseReport[2] = unchecked((byte)x);
            mouseReport[3] = unchecked((byte)(x >> 8));
            mouseReport[4] = unchecked((byte)y);
            mouseReport[5] = unchecked((byte)(y >> 8));
            mouseReport[6] = unchecked((byte)wheel);
            keyboard.Write(mouseReport, 0, mouseReport.Length);
        }

        private void SendFailure()
        {
            int error = Marshal.GetLastWin32Error();
            Fault("Windows could not send input to the foreground app (SendInput error " + error +
                "). If the game runs as administrator, close it and launch it normally.");
        }

        private void CheckLease(object unused)
        {
            lock (gate)
            {
                try
                {
                    if (faulted)
                    {
                        ReleaseAll();
                        return;
                    }
                    if (deadline == 0 && keyboard != null)
                    {
                        // Preserve the neutral device across profile and focus changes.
                        keyboard.WriteByte(3);
                    }
                    if (deadline != 0 && clock.ElapsedMilliseconds >= deadline)
                    {
                        ReleaseAll();
                        Fault("Keyboard input lease expired");
                    }
                }
                catch (Exception error)
                {
                    CloseKeyboard();
                    Fault("Virtual keyboard helper disconnected: " + error.GetBaseException().Message);
                }
            }
        }

        private void ReleaseAll()
        {
            if (keyboard != null)
            {
                try
                {
                    keyboard.WriteByte(4);
                    ExpectKeyboardReply("reset", 3000);
                    hidReleasePending = false;
                    hidButtons = 0;
                }
                catch (Exception error)
                {
                    CloseKeyboard();
                    Fault("Virtual keyboard release could not be confirmed: " + error.GetBaseException().Message);
                }
            }
            heldMouse.RemoveWhere(button => SendMouse(button << 1, 0, 0, 0));
            // Release ordinary keys before modifiers so cleanup keeps chord ordering.
            var keys = new List<ushort>(held.Keys);
            ReleaseKeys(keys, false);
            ReleaseKeys(keys, true);
        }

        private void OpenKeyboard()
        {
            if (!ConnectKeyboard())
            {
                Console.WriteLine("keyboard-sendinput");
                return;
            }
            try
            {
                keyboard.WriteByte(5);
                string response = ReadKeyboardReply(10000);
                if (response == "ready-keyboard-mouse")
                {
                    hidMouse = true;
                    Console.WriteLine("keyboard-mouse-hid");
                    return;
                }
                if (response != "error Expected a virtual keyboard connection request.")
                    throw new IOException(response ?? "The virtual USB input helper disconnected.");

                // The earlier helper supports only the original keyboard connection request.
                CloseKeyboard();
                if (!ConnectKeyboard()) throw new IOException("The virtual keyboard helper could not reconnect.");
                keyboard.WriteByte(0);
                ExpectKeyboardReply("ready", 8000);
                Console.WriteLine("keyboard-hid");
            }
            catch
            {
                CloseKeyboard();
                throw;
            }
        }

        private bool ConnectKeyboard()
        {
            using (var identity = WindowsIdentity.GetCurrent())
            {
                var pipe = new NamedPipeClientStream(".", "CompassLink.Keyboard." + identity.User.Value,
                    PipeDirection.InOut, PipeOptions.Asynchronous);
                try { pipe.Connect(250); }
                catch (TimeoutException)
                {
                    pipe.Dispose();
                    return false;
                }
                catch
                {
                    pipe.Dispose();
                    throw;
                }
                keyboard = pipe;
                keyboardReplies = new StreamReader(keyboard);
                return true;
            }
        }

        private void ExpectKeyboardReply(string expected, int timeoutMs)
        {
            string line = ReadKeyboardReply(timeoutMs);
            if (line != expected) throw new IOException(line ?? "The virtual keyboard helper disconnected.");
        }

        private string ReadKeyboardReply(int timeoutMs)
        {
            var response = keyboardReplies.ReadLineAsync();
            if (!response.Wait(timeoutMs)) throw new TimeoutException("The virtual keyboard helper did not respond.");
            return response.Result;
        }

        private void CloseKeyboard()
        {
            if (keyboardReplies != null) keyboardReplies.Dispose();
            if (keyboard != null) keyboard.Dispose();
            keyboardReplies = null;
            keyboard = null;
            hidMouse = false;
            hidButtons = 0;
        }

        private void ReleaseKeys(List<ushort> keys, bool modifiers)
        {
            foreach (ushort key in keys)
            {
                if ((key >= 0x10 && key <= 0x12) == modifiers && SendKey(held[key], false))
                    held.Remove(key);
            }
        }

        private void Fault(string reason)
        {
            deadline = 0;
            if (faulted)
            {
                Console.Error.WriteLine(reason);
                return;
            }
            faulted = true;
            Console.WriteLine("error " + reason);
        }

        private static KeyboardInput ResolveKey(ushort key)
        {
            if (key == CapsLock) return new KeyboardInput { VirtualKey = CapsLock, ExtraInfo = EventTag };
            IntPtr foreground = GetForegroundWindow();
            uint processId;
            uint thread = foreground == IntPtr.Zero ? 0 : GetWindowThreadProcessId(foreground, out processId);
            uint scan = MapVirtualKeyEx(key, VirtualKeyToExtendedScanCode, GetKeyboardLayout(thread));
            uint prefix = scan >> 8;
            // Navigation keys can share their scan code with the numeric keypad.
            bool extended = prefix == 0xE0 || (key >= 0x21 && key <= 0x28) || key == 0x2D || key == 0x2E;
            uint flags = extended ? ExtendedKey : 0;
            if (scan != 0 && (prefix == 0 || prefix == 0xE0))
            {
                return new KeyboardInput
                {
                    ScanCode = (ushort)(scan & 0xFF),
                    Flags = ScanCodeKey | flags,
                    ExtraInfo = EventTag
                };
            }
            return new KeyboardInput
            {
                VirtualKey = key,
                Flags = flags,
                ExtraInfo = EventTag
            };
        }

        private static bool SendKey(KeyboardInput stroke, bool down)
        {
            var input = new Input { Type = Keyboard };
            if (!down) stroke.Flags |= KeyUp;
            input.Data.Keyboard = stroke;
            return SendInput(1, ref input, InputSize) == 1;
        }

        private static bool SendMouse(uint flags, int x, int y, uint data)
        {
            var input = new Input();
            input.Data.Mouse.X = x;
            input.Data.Mouse.Y = y;
            input.Data.Mouse.Flags = flags;
            input.Data.Mouse.MouseData = data;
            input.Data.Mouse.ExtraInfo = EventTag;
            return SendInput(1, ref input, InputSize) == 1;
        }

        [DllImport("user32.dll", SetLastError = true)]
        private static extern uint SendInput(uint count, ref Input input, int size);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern uint MapVirtualKeyEx(uint code, uint mapType, IntPtr keyboardLayout);

        [DllImport("user32.dll")]
        private static extern IntPtr GetForegroundWindow();

        [DllImport("user32.dll")]
        private static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);

        [DllImport("user32.dll")]
        private static extern IntPtr GetKeyboardLayout(uint threadId);

        [StructLayout(LayoutKind.Sequential)]
        private struct Input
        {
            public uint Type;
            public InputData Data;
        }

        [StructLayout(LayoutKind.Explicit)]
        private struct InputData
        {
            [FieldOffset(0)] public KeyboardInput Keyboard;
            // The full union gives INPUT the size and alignment expected by Win32.
            [FieldOffset(0)] public MouseInput Mouse;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct KeyboardInput
        {
            public ushort VirtualKey, ScanCode;
            public uint Flags, Time;
            public UIntPtr ExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MouseInput
        {
            public int X, Y;
            public uint MouseData, Flags, Time;
            public UIntPtr ExtraInfo;
        }
    }
}
