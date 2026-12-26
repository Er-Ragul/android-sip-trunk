/**
 * Tamil Voice AI — Android Cellular SIM & SIP Trunk Gateway (100% Vanilla JavaScript UI)
 */

import React, { useCallback, useEffect, useState } from "react";
import { Alert, SafeAreaView, ScrollView, StyleSheet, Text, View } from "react-native";
import { StatusBar } from "expo-status-bar";
import { BackendConfigCard } from "./src/components/BackendConfigCard";
import { CallControlCard } from "./src/components/CallControlCard";
import { PermissionCard } from "./src/components/PermissionCard";
import { SipTrunkCard } from "./src/components/SipTrunkCard";
import { TranscriptLog } from "./src/components/TranscriptLog";
import { cellularConnector } from "./src/services/CellularWebRtcConnector";
import { COLORS } from "./src/styles/theme";

function nowStamp() {
  const d = new Date();
  return d.toTimeString().slice(0, 8);
}

export default function App() {
  const [handleCallsAllowed, setHandleCallsAllowed] = useState(false);
  const [autoAnswerEnabled, setAutoAnswerEnabled] = useState(true);
  const [autoAnswerDelayMs, setAutoAnswerDelayMs] = useState(1500);
  const [requireBackendOnline, setRequireBackendOnline] = useState(false);
  const [attendedCallsCount, setAttendedCallsCount] = useState(0);
  const [lastAttendedCaller, setLastAttendedCaller] = useState("");
  const [permissions, setPermissions] = useState({});
  const [backendUrl, setBackendUrl] = useState("https://192.168.1.7:8443");
  const [serverStatus, setServerStatus] = useState(null);
  const [checkingServer, setCheckingServer] = useState(false);

  const [sipPort, setSipPort] = useState("5060");
  const [sipRunning, setSipRunning] = useState(false);
  const [sipEndpoint, setSipEndpoint] = useState("");
  const [useBluetoothHfp, setUseBluetoothHfp] = useState(true);
  const [useSpeakerphone, setUseSpeakerphone] = useState(true);

  const [callState, setCallState] = useState("IDLE");
  const [callerNumber, setCallerNumber] = useState("");
  const [bridgeStatus, setBridgeStatus] = useState("Standby");
  const [bridgeConnected, setBridgeConnected] = useState(false);
  const [logs, setLogs] = useState([]);

  const appendLog = useCallback((role, text) => {
    if (!text) return;
    setLogs((prev) => [
      { id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`, role, text, time: nowStamp() },
      ...prev.slice(0, 39),
    ]);
  }, []);

  const syncBackendSettings = useCallback(
    async (overrides = {}) => {
      const nextBackendUrl = overrides.backendUrl ?? backendUrl;
      const nextBt = overrides.useBluetoothHfp ?? useBluetoothHfp;
      const nextSpeaker = overrides.useSpeakerphone ?? useSpeakerphone;
      const nextDelay = overrides.autoAnswerDelayMs ?? autoAnswerDelayMs;
      await cellularConnector.configureBackend({
        backendUrl: nextBackendUrl,
        useBluetoothHfpBridge: nextBt,
        useSpeakerphoneBridge: nextSpeaker,
        autoAnswerDelayMs: nextDelay,
      });
    },
    [backendUrl, useBluetoothHfp, useSpeakerphone, autoAnswerDelayMs]
  );

  useEffect(() => {
    (async () => {
      try {
        const permState = await cellularConnector.getPermissionStatus();
        setPermissions(permState || {});
        if (typeof permState.handleCallsAllowed === "boolean") {
          setHandleCallsAllowed(permState.handleCallsAllowed);
        }
        const st = await cellularConnector.getBridgeStatus();
        setCallState(st.callState || "IDLE");
        setCallerNumber(st.callerNumber || "");
        setBridgeConnected(Boolean(st.bridgeConnected));
        setSipRunning(Boolean(st.sipTrunkRunning));
        if (typeof st.handleCallsAllowed === "boolean") {
          setHandleCallsAllowed(st.handleCallsAllowed);
        }
        if (typeof st.autoAnswerEnabled === "boolean") {
          setAutoAnswerEnabled(st.autoAnswerEnabled);
        }
        if (typeof st.autoAnswerDelayMs === "number") {
          setAutoAnswerDelayMs(st.autoAnswerDelayMs);
        }
        if (typeof st.requireBackendOnline === "boolean") {
          setRequireBackendOnline(st.requireBackendOnline);
        }
        if (typeof st.useBluetoothHfpBridge === "boolean") {
          setUseBluetoothHfp(st.useBluetoothHfpBridge);
        }
        if (typeof st.useSpeakerphoneBridge === "boolean") {
          setUseSpeakerphone(st.useSpeakerphoneBridge);
        }
        if (st.backendUrl) {
          setBackendUrl(st.backendUrl);
        }
        if (typeof st.attendedCallsCount === "number") {
          setAttendedCallsCount(st.attendedCallsCount);
        }
        if (st.lastAttendedCaller) {
          setLastAttendedCaller(st.lastAttendedCaller);
        }
      } catch (_err) {
        // Ignore startup probe errors in Expo Go / web preview
      }
    })();

    const unsubs = [
      cellularConnector.subscribe("callState", (ev) => {
        setCallState(ev.state || "IDLE");
        setCallerNumber(ev.callerNumber || "");
        appendLog("system", `SIM Call State: ${ev.state} (${ev.callerNumber || "N/A"})`);
      }),
      cellularConnector.subscribe("bridgeStatus", (ev) => {
        const st = ev.status || "INFO";
        setBridgeStatus(ev.message || st);
        if (st === "CONNECTED" || st === "SPEAKING" || st === "LISTENING") {
          setBridgeConnected(true);
        } else if (st === "DISCONNECTED" || st === "ERROR") {
          setBridgeConnected(false);
        }
        appendLog("system", `[${st}] ${ev.message || ""}`);
      }),
      cellularConnector.subscribe("autoAttended", (ev) => {
        if (typeof ev.attendedCallsCount === "number") {
          setAttendedCallsCount(ev.attendedCallsCount);
        }
        if (ev.callerNumber) {
          setLastAttendedCaller(ev.callerNumber);
        }
        appendLog(
          "system",
          `Auto-attended incoming call from ${ev.callerNumber || "Caller"} (${ev.backendOnline ? "AI bridge active" : "AI server offline"})`
        );
      }),
      cellularConnector.subscribe("transcript", (ev) => {
        appendLog("caller", ev.text);
      }),
      cellularConnector.subscribe("assistantReply", (ev) => {
        appendLog("assistant", ev.text);
      }),
      cellularConnector.subscribe("sipTrunk", (ev) => {
        appendLog("system", `SIP [${ev.event}]: ${ev.detail}`);
      }),
    ];

    return () => {
      unsubs.forEach((fn) => fn());
    };
  }, [appendLog]);

  const handleRequestPermissions = async () => {
    try {
      const updated = await cellularConnector.requestAndroidCallPermissions();
      setPermissions(updated || {});
      appendLog(
        "system",
        updated.allGranted
          ? "All Android call/audio permissions granted."
          : "Some Android permissions still pending."
      );
    } catch (err) {
      Alert.alert("Permission Error", err.message || String(err));
    }
  };

  const handleRequestDialerRole = async () => {
    try {
      await cellularConnector.requestDialerRole();
      appendLog("system", "Requested Android InCall / Dialer role.");
    } catch (err) {
      Alert.alert("Dialer Role", err.message || String(err));
    }
  };

  const handleToggleCallConsent = async (nextVal) => {
    if (nextVal && !permissions.allGranted) {
      const updated = await cellularConnector.requestAndroidCallPermissions();
      setPermissions(updated || {});
    }
    await syncBackendSettings();
    await cellularConnector.setAutoAnswerConfig({
      autoAnswerEnabled,
      autoAnswerDelayMs,
      requireBackendOnline,
    });
    const saved = await cellularConnector.setHandleCallsAllowed(nextVal);
    setHandleCallsAllowed(Boolean(saved));
    appendLog(
      "system",
      saved
        ? autoAnswerEnabled
          ? `Call handling ENABLED — incoming SIM calls will be auto-attended after ${autoAnswerDelayMs}ms.`
          : "Call handling ENABLED — tap Answer on incoming calls to bridge to AI."
        : "Call handling DISABLED — incoming SIM calls will not be answered by this app."
    );
  };

  const handleToggleAutoAnswer = async (nextVal) => {
    if (nextVal && !permissions.allGranted) {
      const updated = await cellularConnector.requestAndroidCallPermissions();
      setPermissions(updated || {});
    }
    const saved = await cellularConnector.setAutoAnswerConfig({
      autoAnswerEnabled: nextVal,
      autoAnswerDelayMs,
      requireBackendOnline,
    });
    setAutoAnswerEnabled(Boolean(saved.autoAnswerEnabled));
    if (nextVal && !handleCallsAllowed) {
      const allowed = await cellularConnector.setHandleCallsAllowed(true);
      setHandleCallsAllowed(Boolean(allowed));
    }
    appendLog(
      "system",
      saved.autoAnswerEnabled
        ? `Automatic call attending ENABLED (${saved.autoAnswerDelayMs}ms ring delay).`
        : "Automatic call attending PAUSED (manual answer mode)."
    );
  };

  const handleSelectAutoAnswerDelay = async (delayMs) => {
    setAutoAnswerDelayMs(delayMs);
    await cellularConnector.setAutoAnswerConfig({
      autoAnswerEnabled,
      autoAnswerDelayMs: delayMs,
      requireBackendOnline,
    });
    appendLog(
      "system",
      delayMs === 0
        ? "Auto-answer ring delay set to Instant (0ms)."
        : `Auto-answer ring delay set to ${(delayMs / 1000).toFixed(delayMs % 1000 === 0 ? 0 : 1)}s.`
    );
  };

  const handleToggleRequireBackendOnline = async (nextVal) => {
    setRequireBackendOnline(nextVal);
    await cellularConnector.setAutoAnswerConfig({
      autoAnswerEnabled,
      autoAnswerDelayMs,
      requireBackendOnline: nextVal,
    });
    appendLog(
      "system",
      nextVal
        ? "Auto-answer will wait for AI server to be online & enabled."
        : "Auto-answer will attend calls even when AI server is offline."
    );
  };

  const handleCheckServer = async () => {
    setCheckingServer(true);
    try {
      await syncBackendSettings();
      const st = await cellularConnector.checkBackendCellularStatus(backendUrl);
      setServerStatus(st);
      appendLog(
        "system",
        `Backend connected: ENABLE_CELLULAR_CALLS=${st.enabled}, persona=${st.active_persona}, model=${st.llm_model}`
      );
      if (!st.enabled) {
        Alert.alert(
          "Cellular Feature Disabled",
          "Backend .env has ENABLE_CELLULAR_CALLS=false. Set ENABLE_CELLULAR_CALLS=true in .env to handle cellular calls."
        );
      }
    } catch (err) {
      Alert.alert("Connection Failed", `Could not reach ${backendUrl}: ${err.message || err}`);
      appendLog("system", `Server check failed: ${err.message || err}`);
    } finally {
      setCheckingServer(false);
    }
  };

  const handleToggleSipTrunk = async () => {
    try {
      await syncBackendSettings();
      if (sipRunning) {
        await cellularConnector.stopSipTrunk();
        setSipRunning(false);
        setSipEndpoint("");
      } else {
        const ep = await cellularConnector.startSipTrunk(Number(sipPort) || 5060);
        setSipRunning(true);
        setSipEndpoint(ep || "");
      }
    } catch (err) {
      Alert.alert("SIP Trunk", err.message || String(err));
    }
  };

  const handleToggleBluetoothHfp = async (val) => {
    setUseBluetoothHfp(val);
    await syncBackendSettings({ useBluetoothHfp: val });
    appendLog(
      "system",
      val
        ? "Bluetooth HFP digital bridge ENABLED."
        : "Bluetooth HFP bridge DISABLED (using speakerphone fallback)."
    );
  };

  const handleToggleSpeakerphone = async (val) => {
    setUseSpeakerphone(val);
    await syncBackendSettings({ useSpeakerphone: val });
  };

  const handleTestVoiceBridge = async () => {
    try {
      await syncBackendSettings();
      await cellularConnector.connectAiBridge("Android SIP Test");
    } catch (err) {
      Alert.alert("AI Voice Bridge", err.message || String(err));
    }
  };

  const handleAnswerCall = async () => {
    await cellularConnector.answerIncomingCall();
  };

  const handleHangupCall = async () => {
    await cellularConnector.hangupCall();
    await cellularConnector.disconnectAiBridge();
    setBridgeConnected(false);
    setBridgeStatus("Disconnected");
  };

  const handleSendTestText = async (txt) => {
    await cellularConnector.sendTextToAi(txt);
  };

  const nativeReady = cellularConnector.isNativeModuleAvailable();

  return (
    <SafeAreaView style={styles.safe}>
      <StatusBar style="light" />
      <ScrollView contentContainerStyle={styles.container}>
        <View style={styles.header}>
          <Text style={styles.title}>Tamil Voice AI — Cellular SIP</Text>
          <Text style={styles.subtitle}>
            SIM Call & SIP Trunk Gateway •{" "}
            {nativeReady ? "Native Kotlin Bridge Ready" : "Run expo prebuild + run:android for SIM"}
          </Text>
        </View>

        <PermissionCard
          handleCallsAllowed={handleCallsAllowed}
          autoAnswerEnabled={autoAnswerEnabled}
          autoAnswerDelayMs={autoAnswerDelayMs}
          requireBackendOnline={requireBackendOnline}
          attendedCallsCount={attendedCallsCount}
          lastAttendedCaller={lastAttendedCaller}
          permissions={permissions}
          onToggleHandleCalls={handleToggleCallConsent}
          onToggleAutoAnswer={handleToggleAutoAnswer}
          onSelectAutoAnswerDelay={handleSelectAutoAnswerDelay}
          onToggleRequireBackendOnline={handleToggleRequireBackendOnline}
          onRequestPermissions={handleRequestPermissions}
          onRequestDialerRole={handleRequestDialerRole}
        />

        <BackendConfigCard
          backendUrl={backendUrl}
          onChangeBackendUrl={setBackendUrl}
          serverStatus={serverStatus}
          checkingServer={checkingServer}
          onCheckServer={handleCheckServer}
        />

        <SipTrunkCard
          sipPort={sipPort}
          onChangeSipPort={setSipPort}
          sipRunning={sipRunning}
          sipEndpoint={sipEndpoint}
          useBluetoothHfp={useBluetoothHfp}
          onToggleBluetoothHfp={handleToggleBluetoothHfp}
          useSpeakerphone={useSpeakerphone}
          onToggleSpeakerphone={handleToggleSpeakerphone}
          onToggleSipTrunk={handleToggleSipTrunk}
        />

        <CallControlCard
          callState={callState}
          callerNumber={callerNumber}
          bridgeStatus={bridgeStatus}
          bridgeConnected={bridgeConnected}
          onAnswerCall={handleAnswerCall}
          onHangupCall={handleHangupCall}
          onTestVoiceBridge={handleTestVoiceBridge}
          onSendTestText={handleSendTestText}
        />

        <TranscriptLog entries={logs} onClear={() => setLogs([])} />
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: {
    flex: 1,
    backgroundColor: COLORS.bg,
  },
  container: {
    padding: 16,
    paddingTop: 42,
  },
  header: {
    marginBottom: 16,
  },
  title: {
    color: COLORS.textPrimary,
    fontSize: 22,
    fontWeight: "800",
  },
  subtitle: {
    color: COLORS.textSecondary,
    fontSize: 12.5,
    marginTop: 4,
  },
});
