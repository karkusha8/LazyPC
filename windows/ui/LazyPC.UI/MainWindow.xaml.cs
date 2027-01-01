using Windows.UI;
using LazyPC.UI.Ipc;
using Microsoft.UI;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Windows.Graphics;
using Windows.Storage.Pickers;

namespace LazyPC.UI
{
    public sealed partial class MainWindow : Window
    {
        private readonly WsClient _ipcClient = new();
        private readonly CancellationTokenSource _ipcCancellation = new();

        private Task? _ipcReceiveTask;

        private readonly object _pairingResponseLock = new();
        private TaskCompletionSource<JsonDocument>? _pairingResponseSource;
        private ContentDialog? _activePairingQrDialog;
        private string? _pendingPairingCodePrompt;

        private readonly object _pairingCodeResultLock = new();
        private TaskCompletionSource<string>? _pairingCodeResultSource;
        private string? _activePairingCodeResultId;

        // Connection approval and QR pairing are completely independent UI flows.
        // Connection requests use their own Window; QR uses a ContentDialog.
        private Window? _connectionRequestWindow;
        private readonly object _connectionRequestLock = new();
        private TaskCompletionSource<bool>? _connectionRequestResultSource;

        private int _connectionRequestActive;
        private int _pairingDialogActive;

        private sealed class AccessHistoryEntry
        {
            public string Device { get; set; } = string.Empty;
            public string ConnectionId { get; set; } = string.Empty;
            public bool Accepted { get; set; }
            public DateTime TimestampUtc { get; set; }
        }

        private sealed class FileTransferHistoryEntry
        {
            public string Name { get; set; } = string.Empty;
            public string Direction { get; set; } = string.Empty;
            public string Result { get; set; } = string.Empty;
            public long Size { get; set; }
            public DateTime TimestampUtc { get; set; }
        }

        private sealed class ActiveFileTransfer
        {
            public string Key { get; set; } = string.Empty;
            public string Name { get; set; } = string.Empty;
            public string Direction { get; set; } = string.Empty;
            public long Size { get; set; }
            public long Done { get; set; }
            public string Type { get; set; } = string.Empty;
        }

        private readonly List<AccessHistoryEntry> _accessHistory = new();
        private readonly List<FileTransferHistoryEntry> _fileTransferHistory = new();
        private readonly Dictionary<string, ActiveFileTransfer> _activeFileTransfers = new();
        private bool _fileTransferErrorActive;
        private bool _fileTransferCompletedAttention;
        private readonly string _fileTransferHistoryPath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "LazyPC", "file-transfer-history.json");
        private readonly string _historyFilePath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "LazyPC", "connection-history.json");

        [DllImport("user32.dll")]
        private static extern bool SetForegroundWindow(IntPtr hWnd);

        // =========================================================
        // UI THEME
        // =========================================================

        private static readonly Color LazyPcPurple =
            ColorHelper.FromArgb(0xFF, 0x70, 0x40, 0xD5);

        private static readonly Color LazyPcPurpleDark =
            ColorHelper.FromArgb(0xFF, 0x4F, 0x22, 0xA8);

        private static readonly Color LazyPcPurpleLight =
            ColorHelper.FromArgb(0xFF, 0xEF, 0xE5, 0xFC);

        private static readonly Color LazyPcText =
            ColorHelper.FromArgb(0xFF, 0x22, 0x1F, 0x26);

        private static readonly Color LazyPcWhite =
            ColorHelper.FromArgb(0xFF, 0xFF, 0xFF, 0xFF);

        public MainWindow()
        {
            this.InitializeComponent();

            ApplyLazyPcLightTheme();
            LoadAccessHistory();
            RenderAccessHistory();
            LoadFileTransferHistory();
            RenderFileTransferHistory();

            _ = InitializeIpcAsync();

            this.Closed += MainWindow_Closed;
        }

        private void ApplyLazyPcLightTheme()
        {
            if (Content is FrameworkElement root)
            {
                root.RequestedTheme = ElementTheme.Light;

                // Keep the application surface clean and light.
                if (root is Panel panel)
                {
                    panel.Background =
                        new SolidColorBrush(LazyPcWhite);
                }

                // Button appearance is controlled by the XAML styles.
                // Do not overwrite button colors here.
            }

            // Button styles are controlled by XAML.
        }

        // =========================================================
        // IPC
        // =========================================================

        private async Task InitializeIpcAsync()
        {
            try
            {
                await _ipcClient.ConnectAsync(
                    _ipcCancellation.Token
                );

                System.Diagnostics.Debug.WriteLine(
                    "[IPC] Connected to Agent"
                );
                DispatcherQueue.TryEnqueue(() =>
                {
                    AgentStatusText.Text = "Agent подключён";
                    AgentStatusDot.Fill = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x35, 0xC7, 0x83));
                });

                // Start the single IPC receive loop before requesting data.
                // Otherwise Agent can send trusted_devices, but the UI never reads it.
                _ipcReceiveTask = ReceiveIpcLoopAsync();

                // New connections are established only through trusted-device pairing.
                // The UI does not persist Trusted Device state.
                // Always request the current registry from the Agent when
                // the UI starts. The Agent is the only component that reads
                // the SQLite database.
                await _ipcClient.SendAsync(
                    new
                    {
                        type = "get_trusted_devices"
                    },
                    _ipcCancellation.Token
                );

                System.Diagnostics.Debug.WriteLine(
                    "[IPC] get_trusted_devices SENT"
                );
            }
            catch (OperationCanceledException)
            {
                // Window is closing.
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine(
                    $"[IPC] Connection failed: {ex.Message}"
                );
                DispatcherQueue.TryEnqueue(() =>
                {
                    AgentStatusText.Text = "Agent не подключён";
                    AgentStatusDot.Fill = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xD6, 0x65, 0x65));
                });
            }
        }

        private async Task ReceiveIpcLoopAsync()
        {
            try
            {
                while (!_ipcCancellation.IsCancellationRequested)
                {
                    System.Diagnostics.Debug.WriteLine(
                        "[IPC] Receive loop: WAITING FOR NEXT MESSAGE"
                    );

                    var message =
                        await _ipcClient.ReceiveAsync(
                            _ipcCancellation.Token
                        );

                    if (message is null)
                    {
                        System.Diagnostics.Debug.WriteLine(
                            "[IPC] Receive loop: WebSocket closed"
                        );
                        break;
                    }

                    System.Diagnostics.Debug.WriteLine(
                        "[IPC] Receive loop: MESSAGE ARRIVED"
                    );

                    if (!message.RootElement.TryGetProperty(
                            "type",
                            out var typeProperty))
                    {
                        continue;
                    }

                    string? type =
                        typeProperty.GetString();

                    if (type == "trusted_devices")
                    {
                        // Detach the payload from the receive iteration so the
                        // UI thread can safely process it asynchronously.
                        string rawTrustedDevices =
                            message.RootElement.GetRawText();

                        bool queued = DispatcherQueue.TryEnqueue(
                            () =>
                            {
                                try
                                {
                                    using JsonDocument trustedMessage =
                                        JsonDocument.Parse(rawTrustedDevices);

                                    RenderTrustedDevices(
                                        trustedMessage.RootElement
                                    );
                                }
                                catch (Exception ex)
                                {
                                    Log(
                                        $"[IPC] trusted_devices dispatch failed: {ex}"
                                    );
                                }
                            }
                        );

                        if (!queued)
                        {
                            Log(
                                "[IPC] ERROR: DispatcherQueue.TryEnqueue failed for trusted_devices"
                            );
                        }

                        continue;
                    }

                    if (type == "connection_request")
                    {
                        System.Diagnostics.Debug.WriteLine(
                            "[IPC] connection_request RECEIVED -> dispatching to UI"
                        );

                        // Detach the JSON payload from the receive iteration.
                        // The IPC reader remains completely independent from
                        // the lifetime of the connection-request window.
                        string rawMessage =
                            message.RootElement.GetRawText();

                        bool queued = DispatcherQueue.TryEnqueue(
                            () =>
                            {
                                try
                                {
                                    Log(
                                        "[IPC] connection_request DISPATCHED -> showing dialog"
                                    );

                                    using JsonDocument request =
                                        JsonDocument.Parse(rawMessage);

                                    _ = HandleConnectionRequestAsync(
                                        request
                                    );
                                }
                                catch (Exception ex)
                                {
                                    Log(
                                        $"[IPC] connection_request dispatch failed: {ex}"
                                    );
                                }
                            }
                        );

                        if (!queued)
                        {
                            System.Diagnostics.Debug.WriteLine(
                                "[IPC] ERROR: DispatcherQueue.TryEnqueue failed for connection_request"
                            );
                        }

                        continue;
                    }

                    if (type == "pairing_qr")
                    {
                        TaskCompletionSource<JsonDocument>?
                            source;

                        lock (_pairingResponseLock)
                        {
                            source =
                                _pairingResponseSource;

                            _pairingResponseSource =
                                null;
                        }

                        source?.TrySetResult(
                            message
                        );

                        continue;
                    }

                    if (type == "pairing_code_prompt")
                    {
                        string rawPrompt = message.RootElement.GetRawText();
                        bool queued = DispatcherQueue.TryEnqueue(() =>
                        {
                            _pendingPairingCodePrompt = rawPrompt;
                            Log("[PAIRING] Phone code prompt received; closing QR dialog to enter code");
                            _activePairingQrDialog?.Hide();
                        });

                        if (!queued)
                            Log("[PAIRING] ERROR: Could not dispatch pairing_code_prompt to UI");

                        continue;
                    }

                    if (type == "pairing_code_result")
                    {
                        string rawResult = message.RootElement.GetRawText();
                        string resultPairingId =
                            message.RootElement.TryGetProperty("pairing_id", out var resultIdProperty)
                                ? resultIdProperty.GetString() ?? string.Empty
                                : string.Empty;

                        TaskCompletionSource<string>? source = null;
                        lock (_pairingCodeResultLock)
                        {
                            if (_pairingCodeResultSource is not null &&
                                string.Equals(_activePairingCodeResultId, resultPairingId, StringComparison.Ordinal))
                            {
                                source = _pairingCodeResultSource;
                                _pairingCodeResultSource = null;
                                _activePairingCodeResultId = null;
                            }
                        }

                        source?.TrySetResult(rawResult);
                        continue;
                    }

                    if (type == "pairing_finished")
                    {
                        bool success =
                            message.RootElement.TryGetProperty("success", out var pairedProperty) &&
                            pairedProperty.ValueKind == JsonValueKind.True;
                        string reason =
                            message.RootElement.TryGetProperty("reason", out var reasonProperty)
                                ? reasonProperty.GetString() ?? "unknown"
                                : "unknown";

                        Log($"[PAIRING] Agent pairing finished: success={success}, reason={reason}");

                        // The Agent's actual completion event is pairing_finished.
                        // Older UI code waited for pairing_code_result, which the
                        // Agent does not emit, so a successful pairing timed out
                        // even though the phone had already been saved.
                        TaskCompletionSource<string>? pairingSource = null;
                        string pairingId = string.Empty;

                        lock (_pairingCodeResultLock)
                        {
                            if (_pairingCodeResultSource is not null)
                            {
                                pairingSource = _pairingCodeResultSource;
                                pairingId = _activePairingCodeResultId ?? string.Empty;
                                _pairingCodeResultSource = null;
                                _activePairingCodeResultId = null;
                            }
                        }

                        if (pairingSource is not null)
                        {
                            string completion = JsonSerializer.Serialize(new
                            {
                                pairing_id = pairingId,
                                accepted = success,
                                reason
                            });
                            pairingSource.TrySetResult(completion);
                        }

                        _ = _ipcClient.SendAsync(
                            new { type = "get_trusted_devices" },
                            _ipcCancellation.Token
                        );
                        continue;
                    }

                    if (type == "trusted_device_action_result")
                    {
                        string rawActionResult = message.RootElement.GetRawText();
                        DispatcherQueue.TryEnqueue(async () =>
                        {
                            try
                            {
                                using var resultDocument = JsonDocument.Parse(rawActionResult);
                                var resultRoot = resultDocument.RootElement;
                                bool success = resultRoot.TryGetProperty("success", out var successValue) && successValue.ValueKind == JsonValueKind.True;
                                if (!success)
                                {
                                    string error = GetJsonString(resultRoot, "error");
                                    await ShowErrorAsync(string.IsNullOrWhiteSpace(error) ? "Не удалось изменить доверенное устройство." : error);
                                }
                                await RefreshTrustedDevicesAsync();
                            }
                            catch (Exception ex)
                            {
                                Log($"[DEVICES] Action result handling failed: {ex}");
                            }
                        });
                        continue;
                    }

                    if (type == "file_transfer_event")
                    {
                        string rawFileEvent = message.RootElement.TryGetProperty("event", out var fileEventProperty)
                            ? fileEventProperty.GetRawText()
                            : "{}";
                        DispatcherQueue.TryEnqueue(() => UpdateFileTransferUi(rawFileEvent));
                        continue;
                    }

                    if (type == "file_send_result")
                    {
                        bool accepted = message.RootElement.TryGetProperty("success", out var acceptedProperty) && acceptedProperty.GetBoolean();
                        if (!accepted)
                        {
                            string error = message.RootElement.TryGetProperty("error", out var errorProperty)
                                ? errorProperty.GetString() ?? "Не удалось начать передачу"
                                : "Не удалось начать передачу";
                            DispatcherQueue.TryEnqueue(async () =>
                            {
                                _fileTransferErrorActive = true;
                                UpdateFilesActivityIndicator();
                                await ShowErrorAsync(error);
                            });
                        }
                        continue;
                    }

                    if (type == "ordinary_auth_secret")
                    {
                        string secret =
                            message.RootElement.TryGetProperty(
                                "secret",
                                out var secretProperty)
                                ? secretProperty.GetString()
                                    ?? string.Empty
                                : string.Empty;

                        string sessionId =
                            message.RootElement.TryGetProperty(
                                "session_id",
                                out var sessionProperty)
                                ? sessionProperty.GetString()
                                    ?? string.Empty
                                : string.Empty;

                        if (
                            secret.Length == 9 &&
                            long.TryParse(secret, out _)
                        )
                        {
                            Log(
                                "[IPC] ordinary_auth_secret RECEIVED"
                            );

                            DispatcherQueue.TryEnqueue(
                                () =>
                                {
                                    Log(
                                        "[IPC] ordinary_auth_secret DISPATCHED -> showing secret"
                                    );

                                    _ = ShowOrdinaryAuthSecretAsync(
                                        secret,
                                        sessionId
                                    );
                                }
                            );
                        }
                        else
                        {
                            Log(
                                "[IPC] Invalid ordinary_auth_secret received"
                            );
                        }

                        continue;
                    }

                    System.Diagnostics.Debug.WriteLine(
                        $"[IPC] Unhandled event: {type}"
                    );
                }
            }
            catch (OperationCanceledException)
            {
                // Window is closing.
            }
            catch (ObjectDisposedException)
            {
                // Window is closing.
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine(
                    $"[IPC] Receive loop FAILED: {ex}"
                );
            }
            finally
            {
                System.Diagnostics.Debug.WriteLine(
                    "[IPC] Receive loop STOPPED"
                );
            }
        }

        private async Task HandleConnectionRequestAsync(
            JsonDocument message)
        {
            if (Interlocked.Exchange(
                    ref _connectionRequestActive,
                    1
                ) == 1)
            {
                Log(
                    "[UI] Duplicate connection_request ignored: another request is active"
                );

                return;
            }

            try
            {
                Log("[IPC] HandleConnectionRequestAsync START");

                var root = message.RootElement;

                string deviceId =
                    root.TryGetProperty(
                        "device_id",
                        out var deviceProperty)
                    ? deviceProperty.GetString()
                        ?? "Android"
                    : "Android";

                string connectionId =
                    root.TryGetProperty(
                        "connection_id",
                        out var connectionProperty)
                    ? connectionProperty.GetString()
                        ?? string.Empty
                    : string.Empty;

                var device = new Dictionary<string, string>();

                if (root.TryGetProperty("device", out var deviceInfoProperty))
                {
                    if (deviceInfoProperty.ValueKind == JsonValueKind.Object)
                    {
                        foreach (var propertyName in new[]
                        {
            "platform",
            "manufacturer",
            "model",
            "android_version"
        })
                        {
                            if (deviceInfoProperty.TryGetProperty(
                                    propertyName,
                                    out var valueProperty))
                            {
                                if (valueProperty.ValueKind == JsonValueKind.String)
                                {
                                    string? value = valueProperty.GetString();

                                    if (!string.IsNullOrWhiteSpace(value))
                                    {
                                        device[propertyName] = value.Trim();
                                    }
                                }
                            }
                        }
                    }
                    else if (deviceProperty.ValueKind == JsonValueKind.String)
                    {
                        // Старый формат: "device": "Android"
                        string? legacyPlatform = deviceProperty.GetString();

                        if (!string.IsNullOrWhiteSpace(legacyPlatform))
                        {
                            device["platform"] = legacyPlatform.Trim();
                        }
                    }
                }

                Log(
                    $"[UI] Preparing CONNECTION window: " +
                    $"device={deviceId}, connection={connectionId}"
                );

                bool accepted =
                    await ShowConnectionRequestWindowAsync(
                        deviceId,
                        connectionId,
                        device
                    );
                // The request window may have been the foreground window.
                // Restore the main LazyPC window before continuing the flow.
                if (accepted)
                {
                    Activate();

                    IntPtr mainHwnd =
                        WinRT.Interop.WindowNative.GetWindowHandle(this);

                    if (mainHwnd != IntPtr.Zero)
                    {
                        SetForegroundWindow(mainHwnd);
                    }

                    await Task.Delay(50);
                }

                Log(
                    $"[UI] CONNECTION window closed: accepted={accepted}"
                );

                Log(
                    $"[UI] Sending connection_response: " +
                    $"accepted={accepted}, connection={connectionId}"
                );

                await _ipcClient.SendAsync(
                    new
                    {
                        type = "connection_response",
                        accepted,
                        connection_id = connectionId,
                        device_id = deviceId
                    },
                    _ipcCancellation.Token
                );

                string historyDevice = device.GetValueOrDefault("manufacturer", string.Empty);
                string historyModel = device.GetValueOrDefault("model", string.Empty);
                if (!string.IsNullOrWhiteSpace(historyModel))
                    historyDevice = string.IsNullOrWhiteSpace(historyDevice) ? historyModel : $"{historyDevice} {historyModel}";
                if (string.IsNullOrWhiteSpace(historyDevice))
                    historyDevice = device.GetValueOrDefault("platform", deviceId);
                AddAccessHistory(historyDevice, connectionId, accepted);
                Log("[UI] connection_response sent");
            }
            catch (OperationCanceledException)
            {
                // Window is closing.
            }
            catch (Exception ex)
            {
                Log(
                    $"[IPC] Connection request failed: {ex}"
                );
            }
            finally
            {
                lock (_connectionRequestLock)
                {
                    _connectionRequestResultSource = null;
                }

                Volatile.Write(
                    ref _connectionRequestActive,
                    0
                );

                Log(
                    "[UI] CONNECTION request flow finished"
                );
            }
        }

        private async Task<bool> ShowConnectionRequestWindowAsync(
            string deviceId,
            string connectionId,
            Dictionary<string, string>? device)
        {
            var resultSource =
                new TaskCompletionSource<bool>(
                    TaskCreationOptions.RunContinuationsAsynchronously
                );

            lock (_connectionRequestLock)
            {
                if (_connectionRequestResultSource is not null)
                {
                    Log(
                        "[UI] Connection request window already exists"
                    );

                    return false;
                }

                _connectionRequestResultSource =
                    resultSource;
            }

            // ---------------------------------------------------------
            // LazyPC CONNECTION REQUEST UI
            // ---------------------------------------------------------

            var content = new Border
            {
                Background =
                    new SolidColorBrush(LazyPcWhite),
                Padding =
                    new Thickness(32, 26, 32, 26),
                CornerRadius =
                    new CornerRadius(16)
            };

            var layout = new StackPanel
            {
                Spacing = 10,
                HorizontalAlignment =
                    HorizontalAlignment.Stretch
            };

            layout.Children.Add(
                new TextBlock
                {
                    Text = "LazyPC",
                    FontSize = 16,
                    FontWeight =
                        Microsoft.UI.Text.FontWeights.SemiBold,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            layout.Children.Add(
                new TextBlock
                {
                    Text = "Запрос на подключение",
                    FontSize = 24,
                    FontWeight =
                        Microsoft.UI.Text.FontWeights.SemiBold,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    Margin =
                        new Thickness(0, 4, 0, 2),
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            string platform =
                device?.GetValueOrDefault("platform", "Android")
                ?? "Android";

            string manufacturer =
                device?.GetValueOrDefault("manufacturer", "")
                ?? "";

            string model =
                device?.GetValueOrDefault("model", "")
                ?? "";

            string androidVersion =
                device?.GetValueOrDefault("android_version", "")
                ?? "";

            string deviceName =
                string.IsNullOrWhiteSpace(manufacturer)
                    ? model
                    : string.IsNullOrWhiteSpace(model)
                        ? manufacturer
                        : $"{manufacturer} {model}";

            if (string.IsNullOrWhiteSpace(deviceName))
            {
                deviceName = $"Device {deviceId}";
            }

            layout.Children.Add(
                new TextBlock
                {
                    Text = deviceName,
                    FontSize = 20,
                    FontWeight =
                        Microsoft.UI.Text.FontWeights.SemiBold,
                    Foreground =
                        new SolidColorBrush(LazyPcPurpleDark),
                    HorizontalAlignment =
                        HorizontalAlignment.Center,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center
                }
            );

            string deviceDetails =
                string.IsNullOrWhiteSpace(androidVersion)
                    ? platform
                    : $"{platform} • Android {androidVersion}";

            layout.Children.Add(
                new TextBlock
                {
                    Text = deviceDetails,
                    FontSize = 14,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    Opacity = 0.60,
                    HorizontalAlignment =
                        HorizontalAlignment.Center,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center
                }
            );

            layout.Children.Add(
                new TextBlock
                {
                    Text = "хочет подключиться к этому компьютеру",
                    FontSize = 14,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    Opacity = 0.72,
                    Margin =
                        new Thickness(0, 8, 0, 14),
                    HorizontalAlignment =
                        HorizontalAlignment.Center,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center
                }
            );

            var buttons = new StackPanel
            {
                Orientation =
                    Orientation.Vertical,
                HorizontalAlignment =
                    HorizontalAlignment.Center,
                Spacing = 10
            };

            // Accept: white button with a thin LazyPC-purple border.
            // Hover: fully purple with white text.
            var acceptNormalBrush =
                new SolidColorBrush(LazyPcWhite);

            var acceptBorderBrush =
                new SolidColorBrush(LazyPcPurple);

            var acceptHoverBrush =
                new SolidColorBrush(LazyPcPurple);

            // Decline: white with dark text.
            // Hover: red with white text.
            var declineNormalBrush =
                new SolidColorBrush(LazyPcWhite);

            var declineHoverBrush =
                new SolidColorBrush(
                    ColorHelper.FromArgb(
                        0xFF,
                        0xDC,
                        0x35,
                        0x45
                    )
                );

            var acceptButton = new Button
            {
                Content = "Принять",
                Width = 280,
                Height = 44,
                IsEnabled = true,
                Opacity = 1.0,
                Background = acceptNormalBrush,
                Foreground =
                    new SolidColorBrush(LazyPcPurple),
                BorderBrush =
                    acceptBorderBrush,
                BorderThickness =
                    new Thickness(1),
                CornerRadius =
                    new CornerRadius(10),
                Padding =
                    new Thickness(18, 0, 18, 0)
            };

            var declineButton = new Button
            {
                Content = "Отклонить",
                Width = 280,
                Height = 44,
                IsEnabled = true,
                Opacity = 1.0,
                Background = declineNormalBrush,
                Foreground =
                    new SolidColorBrush(LazyPcText),
                BorderBrush =
                    new SolidColorBrush(
                        ColorHelper.FromArgb(
                            0xFF,
                            0xDD,
                            0xDD,
                            0xDD
                        )
                    ),
                BorderThickness =
                    new Thickness(1),
                CornerRadius =
                    new CornerRadius(10),
                Padding =
                    new Thickness(18, 0, 18, 0)
            };

            // Force the WinUI Button template to use our hover colors.
            acceptButton.Resources["ButtonBackgroundPointerOver"] =
                acceptHoverBrush;
            acceptButton.Resources["ButtonBorderBrushPointerOver"] =
                acceptHoverBrush;
            acceptButton.Resources["ButtonForegroundPointerOver"] =
                new SolidColorBrush(LazyPcWhite);
            acceptButton.Resources["ButtonBackgroundPressed"] =
                acceptHoverBrush;
            acceptButton.Resources["ButtonBorderBrushPressed"] =
                acceptHoverBrush;
            acceptButton.Resources["ButtonForegroundPressed"] =
                new SolidColorBrush(LazyPcWhite);

            declineButton.Resources["ButtonBackgroundPointerOver"] =
                declineHoverBrush;
            declineButton.Resources["ButtonBorderBrushPointerOver"] =
                declineHoverBrush;
            declineButton.Resources["ButtonForegroundPointerOver"] =
                new SolidColorBrush(LazyPcWhite);
            declineButton.Resources["ButtonBackgroundPressed"] =
                declineHoverBrush;
            declineButton.Resources["ButtonBorderBrushPressed"] =
                declineHoverBrush;
            declineButton.Resources["ButtonForegroundPressed"] =
                new SolidColorBrush(LazyPcWhite);

            acceptButton.PointerEntered += (_, _) =>
            {
                acceptButton.Background = acceptHoverBrush;
                acceptButton.Foreground =
                    new SolidColorBrush(LazyPcWhite);
                acceptButton.BorderBrush = acceptHoverBrush;
            };

            acceptButton.PointerExited += (_, _) =>
            {
                acceptButton.Background = acceptNormalBrush;
                acceptButton.Foreground =
                    new SolidColorBrush(LazyPcPurple);
                acceptButton.BorderBrush = acceptBorderBrush;
            };

            declineButton.PointerEntered += (_, _) =>
            {
                declineButton.Background = declineHoverBrush;
                declineButton.Foreground =
                    new SolidColorBrush(LazyPcWhite);
                declineButton.BorderBrush = declineHoverBrush;
            };

            declineButton.PointerExited += (_, _) =>
            {
                declineButton.Background = declineNormalBrush;
                declineButton.Foreground =
                    new SolidColorBrush(LazyPcText);
                declineButton.BorderBrush =
                    new SolidColorBrush(
                        ColorHelper.FromArgb(
                            0xFF,
                            0xDD,
                            0xDD,
                            0xDD
                        )
                    );
            };

            buttons.Children.Add(acceptButton);
            buttons.Children.Add(declineButton);

            layout.Children.Add(buttons);

            content.Child = layout;

            var window = new Window
            {
                Title = "LazyPC — Connection request",
                Content = content
            };

            _connectionRequestWindow = window;

            bool resultAlreadySet = false;

            void Complete(bool accepted)
            {
                if (resultAlreadySet)
                    return;

                resultAlreadySet = true;
                resultSource.TrySetResult(accepted);

                try
                {
                    window.Close();
                }
                catch
                {
                    // Window may already be closing.
                }
            }

            acceptButton.Click += (_, _) =>
            {
                Log("[UI] Connection request: ACCEPT clicked");
                Complete(true);
            };

            declineButton.Click += (_, _) =>
            {
                Log("[UI] Connection request: DECLINE clicked");
                Complete(false);
            };

            window.Closed += (_, _) =>
            {
                if (!resultAlreadySet)
                {
                    Log(
                        "[UI] Connection request window closed " +
                        "without explicit decision -> DECLINE"
                    );

                    resultAlreadySet = true;
                    resultSource.TrySetResult(false);
                }

                lock (_connectionRequestLock)
                {
                    if (ReferenceEquals(
                            _connectionRequestResultSource,
                            resultSource))
                    {
                        _connectionRequestResultSource = null;
                    }
                }

                if (ReferenceEquals(
                        _connectionRequestWindow,
                        window))
                {
                    _connectionRequestWindow = null;
                }
            };

            try
            {
                // WinUI 3 Window has no XAML Width/Height properties.
                // Resize the native AppWindow after creation.
                IntPtr requestHwnd =
                    WinRT.Interop.WindowNative.GetWindowHandle(
                        window
                    );

                if (requestHwnd != IntPtr.Zero)
                {
                    WindowId requestWindowId =
                        Win32Interop.GetWindowIdFromWindow(
                            requestHwnd
                        );

                    AppWindow? appWindow =
                        AppWindow.GetFromWindowId(
                            requestWindowId
                        );

                    appWindow?.Resize(
                        new SizeInt32(
                            500,
                            440
                        )
                    );

                    // Center the request window over the main LazyPC window.
                    IntPtr mainHwnd =
                        WinRT.Interop.WindowNative.GetWindowHandle(
                            this
                        );

                    if (
                        mainHwnd != IntPtr.Zero &&
                        appWindow is not null)
                    {
                        WindowId mainWindowId =
                            Win32Interop.GetWindowIdFromWindow(
                                mainHwnd
                            );

                        AppWindow? mainAppWindow =
                            AppWindow.GetFromWindowId(
                                mainWindowId
                            );

                        if (mainAppWindow is not null)
                        {
                            PointInt32 mainPosition =
                                mainAppWindow.Position;

                            SizeInt32 mainSize =
                                mainAppWindow.Size;

                            SizeInt32 requestSize =
                                appWindow.Size;

                            int x =
                                mainPosition.X +
                                (mainSize.Width -
                                 requestSize.Width) / 2;

                            int y =
                                mainPosition.Y +
                                (mainSize.Height -
                                 requestSize.Height) / 2;

                            appWindow.Move(
                                new PointInt32(x, y)
                            );
                        }
                    }
                }

                window.Activate();

                requestHwnd =
                    WinRT.Interop.WindowNative.GetWindowHandle(
                        window
                    );

                if (requestHwnd != IntPtr.Zero)
                {
                    SetForegroundWindow(requestHwnd);

                    Log(
                        $"[UI] CONNECTION window activated and centered: " +
                        $"hwnd=0x{requestHwnd.ToInt64():X}"
                    );
                }

                Log(
                    "[UI] Styled CONNECTION request window shown"
                );

                return await resultSource.Task.WaitAsync(
                    _ipcCancellation.Token
                );
            }
            finally
            {
                if (!resultSource.Task.IsCompleted)
                {
                    resultSource.TrySetResult(false);
                }

                if (ReferenceEquals(
                        _connectionRequestWindow,
                        window))
                {
                    _connectionRequestWindow = null;
                }
            }
        }

        private void MainWindow_Closed(
            object sender,
            WindowEventArgs args)
        {
            _ipcCancellation.Cancel();

            lock (_pairingResponseLock)
            {
                _pairingResponseSource?.TrySetCanceled();
                _pairingResponseSource = null;
            }

            lock (_pairingCodeResultLock)
            {
                _pairingCodeResultSource?.TrySetCanceled();
                _pairingCodeResultSource = null;
                _activePairingCodeResultId = null;
            }

            try
            {
                _activePairingQrDialog?.Hide();
            }
            catch
            {
                // Dialog may already be closed.
            }
            _activePairingQrDialog = null;

            lock (_connectionRequestLock)
            {
                _connectionRequestResultSource?.TrySetCanceled();
                _connectionRequestResultSource = null;
            }

            try
            {
                _connectionRequestWindow?.Close();
            }
            catch
            {
                // Window may already be closed.
            }

            _connectionRequestWindow = null;

            _ipcClient.Dispose();
            _ipcCancellation.Dispose();
        }

        // =========================================================
        // TRUSTED PAIRING
        // =========================================================

        /// <summary>
        /// Temporary UI test for the connection-request dialog.
        ///
        /// This does not start a real WebRTC connection. It only verifies
        /// that the Windows UI can display the same request that will later
        /// arrive from the Agent through IPC.
        /// </summary>
        private async void TestConnectionRequest_Click(
            object sender,
            RoutedEventArgs e)
        {
            try
            {
                using var message = JsonDocument.Parse(
                    """
                    {
                        "type": "connection_request",
                        "device_id": "742 381 529",
                        "connection_id": "test-connection"
                    }
                    """
                );

                await HandleConnectionRequestAsync(message);
            }
            catch (OperationCanceledException)
            {
                // Window is closing.
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine(
                    $"[TEST] Connection request failed: {ex}"
                );

                await ShowErrorAsync(
                    $"Test request failed:\n{ex.Message}"
                );
            }
        }

        private async void PairNewDevice_Click(
            object sender,
            RoutedEventArgs e)
        {
            // IMPORTANT: do not queue QR behind a connection approval dialog.
            // The previous implementation did exactly that, which made the QR
            // appear immediately after Accept and made it look as if both
            // dialogs belonged to one connection flow.
            if (Volatile.Read(ref _connectionRequestActive) == 1)
            {
                Log("[UI] Pair new device ignored: CONNECTION dialog is active");
                return;
            }

            if (Interlocked.Exchange(ref _pairingDialogActive, 1) == 1)
            {
                Log("[UI] Pair new device ignored: QR pairing is already active");
                return;
            }

            try
            {
                Log("[PAIRING] User clicked Pair new device");
                _pendingPairingCodePrompt = null;

                var responseSource =
                    new TaskCompletionSource<JsonDocument>(
                        TaskCreationOptions.RunContinuationsAsynchronously
                    );

                lock (_pairingResponseLock)
                {
                    if (_pairingResponseSource is not null)
                    {
                        Log("[PAIRING] Existing pairing IPC request detected; aborting new request");
                        return;
                    }

                    _pairingResponseSource = responseSource;
                }

                Log("[PAIRING] Sending pairing_start to Agent");

                await _ipcClient.SendAsync(
                    new
                    {
                        type = "pairing_start"
                    },
                    _ipcCancellation.Token
                );

                Log("[PAIRING] Waiting for pairing_qr from Agent");

                var response =
                    await responseSource.Task.WaitAsync(
                        TimeSpan.FromSeconds(15),
                        _ipcCancellation.Token
                    );

                var root = response.RootElement;

                string? type =
                    root.TryGetProperty("type", out var typeProperty)
                        ? typeProperty.GetString()
                        : null;

                Log($"[PAIRING] Agent response: {type ?? "<no type>"}");

                if (type != "pairing_qr")
                {
                    await ShowErrorAsync(
                        "Unexpected response from LazyPC Agent."
                    );
                    return;
                }

                bool success =
                    root.TryGetProperty(
                        "success",
                        out var successProperty
                    ) && successProperty.GetBoolean();

                if (!success)
                {
                    string error = "Pairing could not be started.";

                    if (root.TryGetProperty(
                            "error",
                            out var errorProperty))
                    {
                        error =
                            errorProperty.GetString() ?? error;
                    }

                    Log($"[PAIRING] Agent rejected pairing: {error}");
                    await ShowErrorAsync(error);
                    return;
                }

                if (!root.TryGetProperty(
                        "path",
                        out var pathProperty))
                {
                    await ShowErrorAsync(
                        "Agent did not provide a QR image."
                    );
                    return;
                }

                string? qrPath = pathProperty.GetString();

                if (string.IsNullOrWhiteSpace(qrPath))
                {
                    await ShowErrorAsync("QR image path is empty.");
                    return;
                }

                Log($"[PAIRING] Showing QR dialog: {qrPath}");
                await ShowPairingQrAsync(qrPath);
                Log("[PAIRING] QR dialog finished");

                string? rawPrompt = _pendingPairingCodePrompt;
                _pendingPairingCodePrompt = null;

                if (string.IsNullOrWhiteSpace(rawPrompt))
                {
                    // The user closed the QR before the phone completed Noise msg1.
                    await _ipcClient.SendAsync(
                        new { type = "pairing_cancel" },
                        _ipcCancellation.Token
                    );
                    return;
                }

                string pairingId;
                int digits;
                using (JsonDocument promptDocument = JsonDocument.Parse(rawPrompt))
                {
                    JsonElement promptRoot = promptDocument.RootElement;
                    pairingId = promptRoot.TryGetProperty("pairing_id", out var idProperty)
                        ? idProperty.GetString() ?? string.Empty
                        : string.Empty;
                    digits = promptRoot.TryGetProperty("digits", out var digitsProperty) &&
                             digitsProperty.TryGetInt32(out int parsedDigits)
                        ? parsedDigits
                        : 0;
                }

                if (pairingId.Length == 0 || digits != 6)
                {
                    Log("[PAIRING] Invalid pairing_code_prompt received");
                    await _ipcClient.SendAsync(
                        new { type = "pairing_code_response", pairing_id = pairingId, code = string.Empty },
                        _ipcCancellation.Token
                    );
                    await ShowErrorAsync("Не удалось открыть ввод кода сопряжения. Создайте новую пару.");
                    return;
                }

                string? enteredCode = await ShowPairingCodeEntryAsync(digits);

                var resultSource = new TaskCompletionSource<string>(
                    TaskCreationOptions.RunContinuationsAsynchronously
                );

                lock (_pairingCodeResultLock)
                {
                    _pairingCodeResultSource = resultSource;
                    _activePairingCodeResultId = pairingId;
                }

                try
                {
                    await _ipcClient.SendAsync(
                        new
                        {
                            type = "pairing_code_response",
                            pairing_id = pairingId,
                            code = enteredCode ?? string.Empty
                        },
                        _ipcCancellation.Token
                    );

                    string rawResult = await resultSource.Task.WaitAsync(
                        TimeSpan.FromSeconds(8),
                        _ipcCancellation.Token
                    );

                    bool accepted = false;
                    using (JsonDocument resultDocument = JsonDocument.Parse(rawResult))
                    {
                        JsonElement resultRoot = resultDocument.RootElement;
                        string resultId = resultRoot.TryGetProperty("pairing_id", out var resultIdProperty)
                            ? resultIdProperty.GetString() ?? string.Empty
                            : string.Empty;
                        accepted =
                            string.Equals(resultId, pairingId, StringComparison.Ordinal) &&
                            resultRoot.TryGetProperty("accepted", out var acceptedProperty) &&
                            acceptedProperty.ValueKind == JsonValueKind.True;
                    }

                    if (!accepted)
                    {
                        Log("[PAIRING] Entered phone code rejected");
                        await ShowErrorAsync("Код не совпадает. Попытка сопряжения завершена. Отсканируйте новый QR-код и попробуйте снова.");
                        return;
                    }

                    Log("[PAIRING] Phone code verified by Agent");
                }
                finally
                {
                    lock (_pairingCodeResultLock)
                    {
                        if (ReferenceEquals(_pairingCodeResultSource, resultSource))
                            _pairingCodeResultSource = null;
                        if (string.Equals(_activePairingCodeResultId, pairingId, StringComparison.Ordinal))
                            _activePairingCodeResultId = null;
                    }
                }
            }
            catch (TimeoutException)
            {
                Log("[PAIRING] Agent did not send pairing_finished within 8 seconds");
                await ShowErrorAsync(
                    "The Agent did not respond in time."
                );
            }
            catch (OperationCanceledException)
            {
                Log("[PAIRING] Pairing cancelled because UI is closing");
            }
            catch (Exception ex)
            {
                Log($"[PAIRING] Pairing failed: {ex}");
                await ShowErrorAsync(
                    $"Could not start pairing:\n{ex.Message}"
                );
            }
            finally
            {
                lock (_pairingResponseLock)
                {
                    _pairingResponseSource = null;
                }

                Volatile.Write(ref _pairingDialogActive, 0);
                Log("[PAIRING] Pairing flow finished");
            }
        }

        // =========================================================
        // PAIRING QR DIALOG
        // =========================================================

        private async Task ShowPairingQrAsync(
            string qrPath)
        {
            if (!File.Exists(qrPath))
            {
                await ShowErrorAsync(
                    "The Agent created the QR, but the image file was not found."
                );

                return;
            }

            var qrImage = new Image
            {
                Width = 220,
                Height = 220,
                Stretch =
                    Microsoft.UI.Xaml.Media.Stretch.Uniform
            };

            var bitmap =
                new BitmapImage();

            using (var stream =
                   File.OpenRead(qrPath))
            {
                await bitmap.SetSourceAsync(
                    stream.AsRandomAccessStream()
                );
            }

            qrImage.Source = bitmap;

            var content = new StackPanel
            {
                Spacing = 18,
                HorizontalAlignment =
                    HorizontalAlignment.Center
            };

            content.Children.Add(
                new TextBlock
                {
                    Text =
                        "Scan this QR code",
                    FontSize = 20,
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            content.Children.Add(
                qrImage
            );

            content.Children.Add(
                new TextBlock
                {
                    Text =
                        "Use LazyPC on your Android device\n" +
                        "to scan and pair this PC.",
                    FontSize = 14,
                    Opacity = 0.65,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center,
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            content.Children.Add(
                new TextBlock
                {
                    Text =
                        "This code can be used once.",
                    FontSize = 13,
                    Opacity = 0.5,
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            var dialog = new ContentDialog
            {
                Title =
                    "Pair new device",

                Content =
                    content,

                CloseButtonText =
                    "Cancel"
            };

            var root = Content?.XamlRoot;

            if (root is null)
            {
                throw new InvalidOperationException(
                    "MainWindow XamlRoot is not available."
                );
            }

            dialog.XamlRoot = root;
            _activePairingQrDialog = dialog;

            try
            {
                Activate();

                IntPtr hwnd =
                    WinRT.Interop.WindowNative.GetWindowHandle(
                        this
                    );

                if (hwnd != IntPtr.Zero)
                {
                    SetForegroundWindow(hwnd);
                }

                Log("[UI] SHOW QR dialog");

                if (!string.IsNullOrWhiteSpace(_pendingPairingCodePrompt))
                {
                    Log("[UI] Pairing code prompt arrived before QR dialog display; skipping QR modal");
                    return;
                }

                await dialog.ShowAsync();

                Log("[UI] HIDE QR dialog");
            }
            catch (Exception ex)
            {
                Log($"[UI] QR dialog failed: {ex}");
                throw;
            }
            finally
            {
                if (ReferenceEquals(_activePairingQrDialog, dialog))
                {
                    _activePairingQrDialog = null;
                }
            }
        }

        // =========================================================
        private async Task<string?> ShowPairingCodeEntryAsync(int digits)
        {
            var instruction = new TextBlock
            {
                Text = "На телефоне отображается код из шести цифр. Введите его здесь.",
                FontSize = 14,
                Foreground = new SolidColorBrush(LazyPcText),
                TextWrapping = Microsoft.UI.Xaml.TextWrapping.Wrap,
                TextAlignment = Microsoft.UI.Xaml.TextAlignment.Center,
                HorizontalAlignment = HorizontalAlignment.Stretch
            };

            var codeBox = new TextBox
            {
                Width = 250,
                MaxLength = digits,
                PlaceholderText = "Шестизначный код",
                HorizontalAlignment = HorizontalAlignment.Center,
                TextAlignment = Microsoft.UI.Xaml.TextAlignment.Center,
                FontSize = 24
            };

            var validationText = new TextBlock
            {
                Text = string.Empty,
                FontSize = 12,
                Foreground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xC4, 0x2B, 0x35)),
                TextWrapping = Microsoft.UI.Xaml.TextWrapping.Wrap,
                TextAlignment = Microsoft.UI.Xaml.TextAlignment.Center
            };

            var content = new StackPanel
            {
                Width = 390,
                Spacing = 14,
                Padding = new Thickness(10, 4, 10, 4),
                HorizontalAlignment = HorizontalAlignment.Center
            };
            content.Children.Add(new TextBlock
            {
                Text = "Сопряжение Trusted Device",
                FontSize = 22,
                FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                Foreground = new SolidColorBrush(LazyPcText),
                HorizontalAlignment = HorizontalAlignment.Center,
                TextAlignment = Microsoft.UI.Xaml.TextAlignment.Center
            });
            content.Children.Add(instruction);
            content.Children.Add(codeBox);
            content.Children.Add(validationText);

            var dialog = new ContentDialog
            {
                Title = "LazyPC — код с телефона",
                Content = content,
                PrimaryButtonText = "Проверить код",
                CloseButtonText = "Отмена",
                DefaultButton = ContentDialogButton.Primary
            };

            string? enteredCode = null;
            dialog.PrimaryButtonClick += (_, args) =>
            {
                string candidate = codeBox.Text.Trim();
                bool valid = candidate.Length == digits;
                foreach (char ch in candidate)
                {
                    if (ch < '0' || ch > '9')
                    {
                        valid = false;
                        break;
                    }
                }

                if (!valid)
                {
                    validationText.Text = "Введите ровно шесть цифр (0–9).";
                    args.Cancel = true;
                    return;
                }

                enteredCode = candidate;
            };

            var root = Content?.XamlRoot;
            if (root is null)
            {
                Log("[PAIRING] Cannot show code entry: XamlRoot is null");
                return null;
            }

            dialog.XamlRoot = root;
            try
            {
                Activate();
                IntPtr hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
                if (hwnd != IntPtr.Zero)
                    SetForegroundWindow(hwnd);

                ContentDialogResult result = await dialog.ShowAsync();
                return result == ContentDialogResult.Primary ? enteredCode : null;
            }
            catch (Exception ex)
            {
                Log($"[PAIRING] Code-entry dialog failed: {ex}");
                return null;
            }
        }

        // ORDINARY V2 AUTH SECRET
        // =========================================================

        private async Task ShowOrdinaryAuthSecretAsync(
            string secret,
            string sessionId)
        {
            if (
                secret.Length != 9 ||
                !long.TryParse(secret, out _)
            )
            {
                Log(
                    "[UI] Refusing to display invalid Ordinary V2 secret"
                );
                return;
            }

            string formatted =
                $"{secret[..3]} " +
                $"{secret[3..6]} " +
                $"{secret[6..]}";

            var codeText = new TextBlock
            {
                Text = formatted,
                FontSize = 42,
                FontWeight =
                    Microsoft.UI.Text.FontWeights.SemiBold,
                Foreground =
                    new SolidColorBrush(LazyPcPurpleDark),
                HorizontalAlignment =
                    HorizontalAlignment.Center,
                TextAlignment =
                    Microsoft.UI.Xaml.TextAlignment.Center
            };

            var content = new StackPanel
            {
                Width = 390,
                Spacing = 14,
                Padding = new Thickness(10, 4, 10, 4),
                HorizontalAlignment =
                    HorizontalAlignment.Center
            };

            content.Children.Add(
                new TextBlock
                {
                    Text = "Код подключения",
                    FontSize = 24,
                    FontWeight =
                        Microsoft.UI.Text.FontWeights.SemiBold,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    HorizontalAlignment =
                        HorizontalAlignment.Center,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center
                }
            );

            content.Children.Add(
                new TextBlock
                {
                    Text =
                        "Введите этот одноразовый код" +
                        "на Android-устройстве.",
                    FontSize = 15,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    Opacity = 0.70,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center,
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            var codeBorder = new Border
            {
                Background =
                    new SolidColorBrush(LazyPcPurpleLight),
                BorderBrush =
                    new SolidColorBrush(
                        ColorHelper.FromArgb(
                            0x35,
                            0x72,
                            0x4B,
                            0xC7
                        )
                    ),
                BorderThickness =
                    new Thickness(1),
                Padding =
                    new Thickness(28, 18, 28, 18),
                CornerRadius =
                    new CornerRadius(14),
                HorizontalAlignment =
                    HorizontalAlignment.Center,
                Child = codeText
            };

            content.Children.Add(codeBorder);

            content.Children.Add(
                new TextBlock
                {
                    Text =
                        "Код действует только для текущего " +
                        "подключения.",
                    FontSize = 13,
                    Foreground =
                        new SolidColorBrush(LazyPcText),
                    Opacity = 0.55,
                    TextAlignment =
                        Microsoft.UI.Xaml.TextAlignment.Center,
                    HorizontalAlignment =
                        HorizontalAlignment.Center
                }
            );

            if (!string.IsNullOrWhiteSpace(sessionId))
            {
                Log(
                    $"[UI] Showing Ordinary V2 secret for session={sessionId}"
                );
            }

            var dialog = new ContentDialog
            {
                Title = "LazyPC",
                Content = content,
                CloseButtonText = "Закрыть"
            };

            var root = Content?.XamlRoot;

            if (root is null)
            {
                Log(
                    "[UI] Cannot show Ordinary V2 secret: XamlRoot is null"
                );
                return;
            }

            dialog.XamlRoot = root;

            try
            {
                Activate();

                IntPtr hwnd =
                    WinRT.Interop.WindowNative.GetWindowHandle(
                        this
                    );

                if (hwnd != IntPtr.Zero)
                {
                    SetForegroundWindow(hwnd);
                }

                Log(
                    "[UI] SHOW Ordinary V2 auth secret"
                );

                await dialog.ShowAsync();

                Log(
                    "[UI] HIDE Ordinary V2 auth secret"
                );
            }
            catch (Exception ex)
            {
                Log(
                    $"[UI] Ordinary V2 secret dialog failed: {ex}"
                );
            }
        }

        // =========================================================
        // TRUSTED DEVICES
        // =========================================================

        private void RenderTrustedDevices(JsonElement root)
        {
            TrustedDevicesPanel.Children.Clear();

            if (root.TryGetProperty("success", out var successValue) &&
                successValue.ValueKind == JsonValueKind.False)
            {
                TrustedDevicesCountText.Text = "Не удалось загрузить список";
                string error = GetJsonString(root, "error");
                AddDevicesInfoCard(!string.IsNullOrWhiteSpace(error) ? error : "Проверьте подключение Agent.");
                return;
            }

            if (!root.TryGetProperty("devices", out var devicesProperty) ||
                devicesProperty.ValueKind != JsonValueKind.Array)
            {
                TrustedDevicesCountText.Text = "Нет данных от Agent";
                AddDevicesInfoCard("Agent не вернул список доверенных устройств. Нажмите «Обновить».");
                Log("[UI] trusted_devices received without a valid devices array");
                return;
            }

            int count = 0;
            foreach (var device in devicesProperty.EnumerateArray())
            {
                count++;
                string deviceId = GetJsonString(device, "device_id");
                if (string.IsNullOrWhiteSpace(deviceId)) deviceId = GetJsonString(device, "id");
                if (string.IsNullOrWhiteSpace(deviceId)) deviceId = GetJsonString(device, "fingerprint");

                string manufacturer = GetJsonString(device, "manufacturer");
                string model = GetJsonString(device, "model");
                string platform = GetJsonString(device, "platform");
                string androidVersion = GetJsonString(device, "android_version");
                string displayName = GetJsonString(device, "display_name");
                if (string.IsNullOrWhiteSpace(displayName)) displayName = GetJsonString(device, "device_name");
                if (string.IsNullOrWhiteSpace(displayName)) displayName = GetJsonString(device, "name");
                string deviceName = !string.IsNullOrWhiteSpace(displayName) ? displayName
                    : !string.IsNullOrWhiteSpace(manufacturer) && !string.IsNullOrWhiteSpace(model) ? $"{manufacturer} {model}"
                    : !string.IsNullOrWhiteSpace(model) ? model
                    : !string.IsNullOrWhiteSpace(manufacturer) ? manufacturer
                    : !string.IsNullOrWhiteSpace(deviceId) ? $"Устройство {deviceId}"
                    : "Android устройство";

                string details = string.IsNullOrWhiteSpace(platform) ? "Доверенное устройство" : platform;
                if (!string.IsNullOrWhiteSpace(androidVersion)) details += $" · Android {androidVersion}";
                bool accessEnabled = device.TryGetProperty("enabled", out var enabledValue) &&
                    (enabledValue.ValueKind == JsonValueKind.True ||
                     (enabledValue.ValueKind == JsonValueKind.Number && enabledValue.TryGetInt32(out int enabledNumber) && enabledNumber != 0));
                // Access state is shown as a compact colored badge, not buried in metadata.

                var card = new Border
                {
                    Padding = new Thickness(16),
                    CornerRadius = new CornerRadius(12),
                    Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xF5, 0xEF, 0xFD)),
                    BorderBrush = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE8, 0xDA, 0xF8)),
                    BorderThickness = new Thickness(1)
                };
                var grid = new Grid();
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var icon = new Border
                {
                    Width = 44, Height = 44, CornerRadius = new CornerRadius(12),
                    Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xEF, 0xE5, 0xFC)),
                    Child = new FontIcon { Glyph = "\uE8EA", FontSize = 21, Foreground = new SolidColorBrush(LazyPcPurpleDark),
                        HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
                };
                Grid.SetColumn(icon, 0);
                grid.Children.Add(icon);

                var textPanel = new StackPanel { Margin = new Thickness(13, 0, 12, 0), VerticalAlignment = VerticalAlignment.Center, Spacing = 3 };
                textPanel.Children.Add(new TextBlock { Text = deviceName, FontSize = 15, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(LazyPcText) });
                textPanel.Children.Add(new TextBlock { Text = details, FontSize = 12, Foreground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x78, 0x6D, 0x89)) });
                Grid.SetColumn(textPanel, 1);
                grid.Children.Add(textPanel);

                var accessBadge = new Border
                {
                    Padding = new Thickness(11, 6, 11, 6),
                    CornerRadius = new CornerRadius(12),
                    Background = new SolidColorBrush(accessEnabled
                        ? ColorHelper.FromArgb(0xFF, 0xE2, 0xF6, 0xEC)
                        : ColorHelper.FromArgb(0xFF, 0xF0, 0xE9, 0xF8)),
                    VerticalAlignment = VerticalAlignment.Center,
                    Child = new TextBlock
                    {
                        Text = accessEnabled ? "Разрешён" : "Приостановлен",
                        FontSize = 12,
                        FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                        Foreground = new SolidColorBrush(accessEnabled
                            ? ColorHelper.FromArgb(0xFF, 0x16, 0x83, 0x5B)
                            : ColorHelper.FromArgb(0xFF, 0x76, 0x61, 0x91))
                    }
                };
                Grid.SetColumn(accessBadge, 2);
                grid.Children.Add(accessBadge);

                var actions = new MenuFlyout();
                var renameItem = new MenuFlyoutItem { Text = "Переименовать", Icon = new FontIcon { Glyph = "\uE70F" } };
                var removeItem = new MenuFlyoutItem { Text = "Отозвать доступ", Icon = new FontIcon { Glyph = "\uE74D" } };
                removeItem.Foreground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xC4, 0x2B, 0x35));
                renameItem.Click += async (_, _) => await RenameTrustedDeviceAsync(deviceId, deviceName);
                removeItem.Click += async (_, _) => await RemoveTrustedDeviceAsync(deviceId, deviceName);
                actions.Items.Add(renameItem);
                actions.Items.Add(new MenuFlyoutSeparator());
                actions.Items.Add(removeItem);

                var actionButton = new Button
                {
                    Width = 38, Height = 38, Padding = new Thickness(0),
                    Content = new FontIcon { Glyph = "\uE712", FontSize = 16 },
                    Background = new SolidColorBrush(Colors.Transparent), BorderThickness = new Thickness(0),
                    Flyout = actions, VerticalAlignment = VerticalAlignment.Center
                };
                ToolTipService.SetToolTip(actionButton, "Управление доступом устройства");
                Grid.SetColumn(actionButton, 3);
                grid.Children.Add(actionButton);
                card.Child = grid;
                TrustedDevicesPanel.Children.Add(card);
            }

            TrustedDevicesCountText.Text = count switch
            {
                0 => "Нет добавленных устройств",
                1 => "1 доверенное устройство",
                _ => $"{count} доверенных устройств"
            };
            if (count == 0)
                AddDevicesInfoCard("Здесь появятся телефоны, которые вы добавили через «Добавить устройство». Запросы на подключение будут появляться отдельно только при их поступлении.");

            Log($"[UI] Trusted Devices rendered: {count}");
        }

        private void AddDevicesInfoCard(string message)
        {
            TrustedDevicesPanel.Children.Add(new Border
            {
                Padding = new Thickness(16), CornerRadius = new CornerRadius(12),
                Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xF7, 0xF2, 0xFD)),
                BorderBrush = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE8, 0xDA, 0xF8)),
                BorderThickness = new Thickness(1),
                Child = new TextBlock { Text = message, TextWrapping = Microsoft.UI.Xaml.TextWrapping.Wrap,
                    FontSize = 13, Foreground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x78, 0x6D, 0x89)) }
            });
        }

        private async Task RefreshTrustedDevicesAsync()
        {
            TrustedDevicesCountText.Text = "Обновление списка…";
            await _ipcClient.SendAsync(new { type = "get_trusted_devices" }, _ipcCancellation.Token);
        }

        private async void RefreshTrustedDevices_Click(object sender, RoutedEventArgs e)
        {
            try { await RefreshTrustedDevicesAsync(); }
            catch (Exception ex) { await ShowErrorAsync($"Не удалось обновить устройства:\n{ex.Message}"); }
        }

        private async Task RenameTrustedDeviceAsync(string deviceId, string currentName)
        {
            if (string.IsNullOrWhiteSpace(deviceId))
            {
                await ShowErrorAsync("Agent не передал идентификатор устройства; переименование недоступно.");
                return;
            }
            var input = new TextBox { Text = currentName, PlaceholderText = "Название устройства", MaxLength = 64 };
            var dialog = new ContentDialog { Title = "Переименовать устройство", Content = input,
                PrimaryButtonText = "Сохранить", CloseButtonText = "Отмена", DefaultButton = ContentDialogButton.Primary,
                XamlRoot = Content.XamlRoot };
            if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
            string newName = input.Text.Trim();
            if (newName.Length == 0) { await ShowErrorAsync("Название не может быть пустым."); return; }
            await _ipcClient.SendAsync(new { type = "rename_trusted_device", device_id = deviceId, display_name = newName }, _ipcCancellation.Token);
        }

        private async Task RemoveTrustedDeviceAsync(string deviceId, string deviceName)
        {
            if (string.IsNullOrWhiteSpace(deviceId))
            {
                await ShowErrorAsync("Agent не передал идентификатор устройства; отзыв доступа невозможен.");
                return;
            }
            var dialog = new ContentDialog { Title = "Отозвать доступ?",
                Content = $"Устройство «{deviceName}» больше не сможет подключаться как доверенное.",
                PrimaryButtonText = "Отозвать", CloseButtonText = "Отмена", DefaultButton = ContentDialogButton.Close,
                XamlRoot = Content.XamlRoot };
            if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
            await _ipcClient.SendAsync(new { type = "remove_trusted_device", device_id = deviceId }, _ipcCancellation.Token);
        }

        private void SetNavigationState(bool filesSelected)
        {
            var selectedBackground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE9, 0xDD, 0xFC));
            var selectedForeground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x5B, 0x2C, 0xB7));
            var idleBackground = new SolidColorBrush(ColorHelper.FromArgb(0x00, 0x00, 0x00, 0x00));
            var idleForeground = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x21, 0x16, 0x33));

            HomeNavButton.Background = filesSelected ? idleBackground : selectedBackground;
            HomeNavButton.Foreground = filesSelected ? idleForeground : selectedForeground;
            FilesNavButton.Background = filesSelected ? selectedBackground : idleBackground;
            FilesNavButton.Foreground = filesSelected ? selectedForeground : idleForeground;
        }

        private void ShowHomeContent()
        {
            DevicesSection.Visibility = Visibility.Visible;
            HistorySection.Visibility = Visibility.Collapsed;
            FilesSection.Visibility = Visibility.Collapsed;
            SetNavigationState(false);
        }

        private void NavigateHome_Click(object sender, RoutedEventArgs e)
        {
            ShowHomeContent();
            MainScrollViewer.ChangeView(null, 0, null);
        }

        private void NavigateDevices_Click(object sender, RoutedEventArgs e)
        {
            ShowHomeContent();
            DevicesSection.StartBringIntoView();
        }

        private void NavigateHistory_Click(object sender, RoutedEventArgs e)
        {
            // Access history is intentionally not exposed in the lightweight desktop UI.
            ShowHomeContent();
        }

        private void NavigateFiles_Click(object sender, RoutedEventArgs e)
        {
            // Opening Files acknowledges completed/error notifications.
            // Active transfers keep the green indicator visible.
            if (_activeFileTransfers.Count == 0)
            {
                _fileTransferErrorActive = false;
                _fileTransferCompletedAttention = false;
            }

            DevicesSection.Visibility = Visibility.Collapsed;
            HistorySection.Visibility = Visibility.Collapsed;
            FilesSection.Visibility = Visibility.Visible;
            SetNavigationState(true);
            MainScrollViewer.ChangeView(null, 0, null);
            FilesSection.StartBringIntoView();
            RenderActiveFileTransfers();
            RenderFileTransferHistory();
            UpdateFilesActivityIndicator();
        }

        private Task ShowToastlessInfoAsync(string message)
        {
            Log($"[UI] {message}");
            return Task.CompletedTask;
        }

        private void LoadAccessHistory()
        {
            try
            {
                if (!File.Exists(_historyFilePath)) return;
                var loaded = JsonSerializer.Deserialize<List<AccessHistoryEntry>>(File.ReadAllText(_historyFilePath));
                if (loaded is not null) _accessHistory.AddRange(loaded.Take(100));
            }
            catch (Exception ex) { Log($"[HISTORY] Could not load history: {ex.Message}"); }
        }

        private void AddAccessHistory(string device, string connectionId, bool accepted)
        {
            _accessHistory.Insert(0, new AccessHistoryEntry { Device = device, ConnectionId = connectionId,
                Accepted = accepted, TimestampUtc = DateTime.UtcNow });
            if (_accessHistory.Count > 100) _accessHistory.RemoveRange(100, _accessHistory.Count - 100);
            try
            {
                string? directory = Path.GetDirectoryName(_historyFilePath);
                if (!string.IsNullOrWhiteSpace(directory)) Directory.CreateDirectory(directory);
                File.WriteAllText(_historyFilePath, JsonSerializer.Serialize(_accessHistory, new JsonSerializerOptions { WriteIndented = true }));
            }
            catch (Exception ex) { Log($"[HISTORY] Could not save history: {ex.Message}"); }
            RenderAccessHistory();
        }

        private void RenderAccessHistory()
        {
            if (HistoryPanel is null) return;
            HistoryPanel.Children.Clear();
            if (_accessHistory.Count == 0)
            {
                HistoryPanel.Children.Add(new TextBlock { Text = "Пока нет обработанных запросов на подключение.",
                    FontSize = 13, Opacity = 0.58, Margin = new Thickness(0, 4, 0, 0) });
                return;
            }
            foreach (var item in _accessHistory.Take(12))
            {
                var row = new Grid { Margin = new Thickness(14, 10, 14, 10) };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel { Spacing = 3 };
                info.Children.Add(new TextBlock { Text = item.Device, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, FontSize = 14 });
                info.Children.Add(new TextBlock { Text = item.TimestampUtc.ToLocalTime().ToString("dd.MM.yyyy HH:mm"), FontSize = 12, Opacity = 0.58 });
                Grid.SetColumn(info, 0); row.Children.Add(info);
                var state = new TextBlock { Text = item.Accepted ? "Разрешено" : "Отклонено", FontSize = 12,
                    Foreground = new SolidColorBrush(item.Accepted ? ColorHelper.FromArgb(0xFF, 0x1A, 0x9B, 0x65) : ColorHelper.FromArgb(0xFF, 0xC4, 0x42, 0x42)),
                    VerticalAlignment = VerticalAlignment.Center };
                Grid.SetColumn(state, 1); row.Children.Add(state);
                HistoryPanel.Children.Add(new Border { Child = row, CornerRadius = new CornerRadius(10),
                    Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xF5, 0xEF, 0xFD)),
                    BorderBrush = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE8, 0xDA, 0xF8)), BorderThickness = new Thickness(1) });
            }
        }

        private static string GetJsonString(
            JsonElement element,
            string propertyName)
        {
            if (!element.TryGetProperty(
                    propertyName,
                    out var property))
            {
                return string.Empty;
            }

            return property.ValueKind == JsonValueKind.String
                ? property.GetString() ?? string.Empty
                : string.Empty;
        }

        private void LoadFileTransferHistory()
        {
            try
            {
                if (!File.Exists(_fileTransferHistoryPath)) return;
                var loaded = JsonSerializer.Deserialize<List<FileTransferHistoryEntry>>(
                    File.ReadAllText(_fileTransferHistoryPath));
                if (loaded is not null) _fileTransferHistory.AddRange(loaded.Take(100));
            }
            catch (Exception ex) { Log($"[FILES] Could not load transfer history: {ex.Message}"); }
        }

        private void SaveFileTransferHistory()
        {
            try
            {
                string? directory = Path.GetDirectoryName(_fileTransferHistoryPath);
                if (!string.IsNullOrWhiteSpace(directory)) Directory.CreateDirectory(directory);
                File.WriteAllText(_fileTransferHistoryPath,
                    JsonSerializer.Serialize(_fileTransferHistory,
                        new JsonSerializerOptions { WriteIndented = true }));
            }
            catch (Exception ex) { Log($"[FILES] Could not save transfer history: {ex.Message}"); }
        }

        private void AddFileTransferHistory(ActiveFileTransfer transfer, string result)
        {
            _fileTransferHistory.Insert(0, new FileTransferHistoryEntry
            {
                Name = transfer.Name, Direction = transfer.Direction, Result = result,
                Size = transfer.Size, TimestampUtc = DateTime.UtcNow
            });
            if (_fileTransferHistory.Count > 100)
                _fileTransferHistory.RemoveRange(100, _fileTransferHistory.Count - 100);
            SaveFileTransferHistory();
            RenderFileTransferHistory();
        }

        private static string FormatFileSize(long bytes)
        {
            if (bytes < 0) return "—";
            string[] units = { "Б", "КБ", "МБ", "ГБ", "ТБ" };
            double value = bytes;
            int unit = 0;
            while (value >= 1024 && unit < units.Length - 1) { value /= 1024; unit++; }
            return $"{value:0.#} {units[unit]}";
        }

        private void UpdateFileTransferUi(string rawEvent)
        {
            try
            {
                using var document = JsonDocument.Parse(rawEvent);
                var root = document.RootElement;
                string type = root.TryGetProperty("type", out var typeValue) ? typeValue.GetString() ?? "" : "";
                string name = root.TryGetProperty("name", out var nameValue) ? nameValue.GetString() ?? "file" : "file";
                long size = root.TryGetProperty("size", out var sizeValue) && sizeValue.TryGetInt64(out var parsedSize) ? parsedSize : 0;
                long done = root.TryGetProperty("done", out var doneValue) && doneValue.TryGetInt64(out var parsedDone) ? parsedDone : 0;
                string transferId = root.TryGetProperty("transfer_id", out var idValue) ? idValue.GetString() ?? "" : "";
                string key = !string.IsNullOrWhiteSpace(transferId) ? transferId : name;
                string direction = type.StartsWith("receive_", StringComparison.Ordinal) ? "Получение с телефона" : "Отправка на телефон";

                if (type is "send_started" or "receive_started")
                {
                    _fileTransferErrorActive = false;
                    _activeFileTransfers[key] = new ActiveFileTransfer
                    {
                        Key = key, Name = name, Direction = direction, Size = size, Done = done, Type = type
                    };
                }
                else if (type is "send_progress" or "receive_progress")
                {
                    if (!_activeFileTransfers.TryGetValue(key, out var transfer))
                    {
                        transfer = new ActiveFileTransfer { Key = key, Name = name, Direction = direction };
                        _activeFileTransfers[key] = transfer;
                    }
                    transfer.Name = name; transfer.Direction = direction;
                    if (size > 0) transfer.Size = size;
                    transfer.Done = Math.Max(0, done); transfer.Type = type;
                }
                else if (type is "send_complete" or "receive_complete" or "error")
                {
                    if (!_activeFileTransfers.TryGetValue(key, out var transfer))
                        transfer = new ActiveFileTransfer { Key = key, Name = name, Direction = direction, Size = size, Done = done };
                    if (size > 0) transfer.Size = size;
                    if (done > 0) transfer.Done = done;
                    _activeFileTransfers.Remove(key);
                    if (type is "send_complete" or "receive_complete")
                        _fileTransferCompletedAttention = true;
                    AddFileTransferHistory(transfer, type == "error" ? "Ошибка" : "Успешно");
                    _fileTransferErrorActive = type == "error";
                }
                else return;

                string status = type switch
                {
                    "send_started" or "send_progress" => $"Отправка на телефон: {name}",
                    "receive_started" or "receive_progress" => $"Получение с телефона: {name}",
                    "send_complete" => $"Отправлено на телефон: {name}",
                    "receive_complete" => $"Получено с телефона: {name}",
                    "error" => $"Ошибка передачи: {name}",
                    _ => ""
                };
                if (!string.IsNullOrWhiteSpace(status))
                {
                    FileTransferStatusText.Text = status;
                    FileTransferProgressBar.Value = size > 0
                        ? Math.Clamp(done * 100.0 / size, 0.0, 100.0)
                        : (type.EndsWith("complete", StringComparison.Ordinal) ? 100 : 0);
                    FileTransferProgressBar.Visibility = type == "error" ? Visibility.Collapsed : Visibility.Visible;
                }

                RenderActiveFileTransfers();
                UpdateFilesActivityIndicator();
            }
            catch (Exception ex) { Log($"[FILES] Invalid progress event: {ex.Message}"); }
        }

        private void UpdateFilesActivityIndicator()
        {
            if (FilesActivityDot is null) return;

            if (_fileTransferErrorActive)
                FilesActivityDot.Fill = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE0, 0x52, 0x52));
            else if (_activeFileTransfers.Count > 0 || _fileTransferCompletedAttention)
                FilesActivityDot.Fill = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0x28, 0xB8, 0x79));
            else
                FilesActivityDot.Fill = new SolidColorBrush(ColorHelper.FromArgb(0x00, 0x00, 0x00, 0x00));
        }

        private void RenderActiveFileTransfers()
        {
            if (ActiveTransfersPanel is null) return;
            ActiveTransfersPanel.Children.Clear();
            ActiveTransfersCountText.Text = _activeFileTransfers.Count == 0
                ? "Нет активных передач" : $"{_activeFileTransfers.Count} активн.";
            if (_activeFileTransfers.Count == 0)
            {
                ActiveTransfersPanel.Children.Add(new TextBlock
                {
                    Text = "Сейчас файлы не передаются.", FontSize = 13, Opacity = 0.58,
                    Margin = new Thickness(2, 4, 2, 4)
                });
                return;
            }

            foreach (var transfer in _activeFileTransfers.Values.ToList())
            {
                double percent = transfer.Size > 0 ? Math.Clamp(transfer.Done * 100.0 / transfer.Size, 0, 100) : 0;
                var card = new Border
                {
                    Padding = new Thickness(14), CornerRadius = new CornerRadius(12),
                    Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xFA, 0xF8, 0xFD)),
                    BorderBrush = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE8, 0xE2, 0xF0)),
                    BorderThickness = new Thickness(1)
                };
                var stack = new StackPanel { Spacing = 8 };
                var header = new Grid();
                header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var title = new StackPanel { Spacing = 2 };
                title.Children.Add(new TextBlock { Text = transfer.Name, FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
                title.Children.Add(new TextBlock { Text = $"{transfer.Direction} · {FormatFileSize(transfer.Size)}", FontSize = 12, Opacity = 0.58 });
                Grid.SetColumn(title, 0); header.Children.Add(title);
                var percentText = new TextBlock
                {
                    Text = transfer.Size > 0 ? $"{percent:0}%" : "…",
                    Foreground = new SolidColorBrush(LazyPcPurple),
                    FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(percentText, 1); header.Children.Add(percentText);
                stack.Children.Add(header);
                stack.Children.Add(new ProgressBar { Minimum = 0, Maximum = 100, Value = percent, Height = 6 });
                stack.Children.Add(new TextBlock { Text = $"{FormatFileSize(transfer.Done)} из {FormatFileSize(transfer.Size)}", FontSize = 11, Opacity = 0.55 });
                card.Child = stack;
                ActiveTransfersPanel.Children.Add(card);
            }
        }

        private void RenderFileTransferHistory()
        {
            if (FileTransferHistoryPanel is null) return;
            FileTransferHistoryPanel.Children.Clear();
            if (_fileTransferHistory.Count == 0)
            {
                FileTransferHistoryPanel.Children.Add(new TextBlock
                {
                    Text = "История передач пока пуста.", FontSize = 13, Opacity = 0.58,
                    Margin = new Thickness(2, 4, 2, 4)
                });
                return;
            }

            foreach (var item in _fileTransferHistory.Take(30))
            {
                var row = new Grid { Margin = new Thickness(12, 10, 12, 10) };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                bool failed = item.Result == "Ошибка";
                row.Children.Add(new FontIcon
                {
                    Glyph = failed ? "\uE783" : "\uE8A5", FontSize = 18,
                    Foreground = new SolidColorBrush(failed
                        ? ColorHelper.FromArgb(0xFF, 0xD6, 0x65, 0x65)
                        : ColorHelper.FromArgb(0xFF, 0x28, 0xA8, 0x72)),
                    VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 12, 0)
                });
                var info = new StackPanel { Spacing = 2 };
                info.Children.Add(new TextBlock { Text = item.Name, FontSize = 13, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
                info.Children.Add(new TextBlock
                {
                    Text = $"{item.Direction} · {FormatFileSize(item.Size)} · {item.TimestampUtc.ToLocalTime():dd.MM.yyyy HH:mm}",
                    FontSize = 11, Opacity = 0.58
                });
                Grid.SetColumn(info, 1); row.Children.Add(info);
                var result = new TextBlock
                {
                    Text = item.Result, FontSize = 12,
                    Foreground = new SolidColorBrush(failed
                        ? ColorHelper.FromArgb(0xFF, 0xD6, 0x65, 0x65)
                        : ColorHelper.FromArgb(0xFF, 0x28, 0xA8, 0x72)),
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(result, 2); row.Children.Add(result);
                FileTransferHistoryPanel.Children.Add(new Border
                {
                    Child = row, CornerRadius = new CornerRadius(10),
                    Background = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xF5, 0xEF, 0xFD)),
                    BorderBrush = new SolidColorBrush(ColorHelper.FromArgb(0xFF, 0xE8, 0xDA, 0xF8)),
                    BorderThickness = new Thickness(1)
                });
            }
        }

        private async void SendFileToPhone_Click(object sender, RoutedEventArgs e)
        {
            try
            {
                var picker = new FileOpenPicker();
                picker.FileTypeFilter.Add("*");
                IntPtr hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
                WinRT.Interop.InitializeWithWindow.Initialize(picker, hwnd);
                var file = await picker.PickSingleFileAsync();
                if (file is null) return;
                await _ipcClient.SendAsync(new { type = "send_file_to_phone", path = file.Path }, _ipcCancellation.Token);
                Log($"[FILES] Send request queued: {file.Name}");
            }
            catch (OperationCanceledException) { }
            catch (Exception ex)
            {
                Log($"[FILES] Could not start file transfer: {ex}");
                await ShowErrorAsync($"Не удалось отправить файл:\n{ex.Message}");
            }
        }

        // =========================================================
        // LOGGING
        // =========================================================

        private static void Log(string message)
        {
            System.Diagnostics.Debug.WriteLine(message);
            Console.WriteLine(message);
        }

        // =========================================================
        // ERROR
        // =========================================================

        private async Task ShowErrorAsync(
            string message)
        {
            var dialog = new ContentDialog
            {
                Title = "LazyPC",

                Content =
                    new TextBlock
                    {
                        Text = message,
                        TextWrapping =
                            Microsoft.UI.Xaml.TextWrapping.Wrap
                    },

                CloseButtonText = "OK"
            };

            var root = Content?.XamlRoot;

            if (root is null)
            {
                Log(
                    $"[UI] Cannot show error dialog because XamlRoot is null: {message}"
                );

                return;
            }

            dialog.XamlRoot = root;

            try
            {
                Activate();

                IntPtr hwnd =
                    WinRT.Interop.WindowNative.GetWindowHandle(
                        this
                    );

                if (hwnd != IntPtr.Zero)
                {
                    SetForegroundWindow(hwnd);
                }

                await dialog.ShowAsync();
            }
            catch (Exception ex)
            {
                Log(
                    $"[UI] Error dialog failed: {ex}"
                );
            }
        }
    }
}