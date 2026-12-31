package jwtc.android.chess.services;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import androidx.annotation.Nullable;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

public abstract class SocketConnectService extends Service {
    /**
     * A message can hold a whole Game, a few thousand characters. A sender that never ends a line
     * would fill memory.
     */
    static final int MAX_LINE_LENGTH = 100000;

    private final Object connectionLock = new Object();
    private final ArrayList<ClientConnection> clientConnections = new ArrayList<>();
    private final Messenger messengerFromActivity =
            new Messenger(
                    new Handler(Looper.getMainLooper()) {
                        @Override
                        public void handleMessage(Message msg) {
                            onActivityMessage(msg);
                        }
                    });

    private Messenger activityMessenger = null;
    private Thread acceptThread = null;
    private Thread connectThread = null;
    private volatile Socket connectingSocket = null;
    private ServerSocket serverSocket = null;
    private int nextClientId = 1;
    private boolean shuttingDown = false;

    protected abstract void onActivityMessage(Message msg);

    protected abstract void onClientConnected(
            ClientConnection connection, boolean outgoingConnection);

    protected abstract void onClientDisconnected(
            ClientConnection connection, boolean outgoingConnection);

    protected abstract void onLineReceived(ClientConnection connection, String line);

    protected abstract void onSocketError(Exception exception);

    protected String getLogTag() {
        return getClass().getSimpleName();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        Log.d(getLogTag(), "onBind");
        return messengerFromActivity.getBinder();
    }

    @Override
    public void onDestroy() {
        Log.i(getLogTag(), "onDestroy");
        stopConnections();
        super.onDestroy();
    }

    protected void registerActivityMessenger(Messenger messenger) {
        activityMessenger = messenger;
    }

    protected void unregisterActivityMessenger(Messenger messenger) {
        if (activityMessenger != null && activityMessenger.equals(messenger)) {
            activityMessenger = null;
        }
    }

    protected void notifyActivity(int what) {
        notifyActivity(what, null);
    }

    protected void notifyActivity(int what, Bundle data) {
        if (activityMessenger == null) {
            Log.d(getLogTag(), "notifyActivity but activityMessenger is null");
            return;
        }

        try {
            Message message = Message.obtain(null, what);
            if (data != null) {
                message.setData(data);
            }
            activityMessenger.send(message);
        } catch (RemoteException e) {
            Log.d(getLogTag(), "notifyActivity failed", e);
        }
    }

    /** Returns false when the port cannot be opened, for example because another app uses it. */
    protected boolean startHosting(final int port) {
        stopConnections();
        shuttingDown = false;
        final ServerSocket listeningSocket;
        try {
            listeningSocket = new ServerSocket(port);
        } catch (IOException e) {
            Log.w(getLogTag(), "Could not open port " + port, e);
            return false;
        }
        Log.d(getLogTag(), "ServerSocket created on port " + port);
        serverSocket = listeningSocket;
        acceptThread =
                new Thread(
                        () -> {
                            try {
                                while (!shuttingDown && !listeningSocket.isClosed()) {
                                    attachSocket(listeningSocket.accept(), false);
                                }
                            } catch (IOException e) {
                                if (!shuttingDown) {
                                    Log.d(getLogTag(), "Host loop failed", e);
                                    onSocketError(e);
                                }
                            }
                        });
        acceptThread.start();
        return true;
    }

    protected void startClient(final String hostIp, final int port) {
        stopConnections();
        shuttingDown = false;
        final Socket socket = new Socket();
        connectingSocket = socket;
        connectThread =
                new Thread(
                        () -> {
                            try {
                                socket.connect(
                                        new InetSocketAddress(InetAddress.getByName(hostIp), port));
                                attachSocket(socket, true);
                            } catch (IOException e) {
                                // A cancelled attempt must not report to the session after it.
                                if (connectingSocket == socket) {
                                    Log.d(getLogTag(), "Client connect failed", e);
                                    onSocketError(e);
                                }
                            }
                        });
        connectThread.start();
    }

    protected void stopConnections() {
        shuttingDown = true;

        Thread currentAcceptThread = acceptThread;
        acceptThread = null;
        if (currentAcceptThread != null) {
            currentAcceptThread.interrupt();
        }

        Thread currentConnectThread = connectThread;
        connectThread = null;
        if (currentConnectThread != null) {
            currentConnectThread.interrupt();
        }

        Socket currentConnectingSocket = connectingSocket;
        connectingSocket = null;
        if (currentConnectingSocket != null) {
            try {
                currentConnectingSocket.close();
            } catch (IOException e) {
                Log.d(getLogTag(), "Could not close connecting socket", e);
            }
        }

        closeServerSocket();

        List<ClientConnection> snapshot = getClientConnectionsSnapshot();
        for (ClientConnection connection : snapshot) {
            closeClientConnection(connection);
        }

        synchronized (connectionLock) {
            clientConnections.clear();
        }
    }

    protected void sendLine(ClientConnection connection, String line) {
        if (connection == null || line == null) {
            return;
        }

        new Thread(
                        () -> {
                            try {
                                connection.writeLine(line);
                            } catch (IOException e) {
                                Log.d(getLogTag(), "Could not write to socket", e);
                                closeClientConnection(connection);
                            }
                        })
                .start();
    }

    protected void broadcastLine(String line) {
        for (ClientConnection connection : getClientConnectionsSnapshot()) {
            sendLine(connection, line);
        }
    }

    protected List<ClientConnection> getClientConnectionsSnapshot() {
        synchronized (connectionLock) {
            return new ArrayList<>(clientConnections);
        }
    }

    protected void closeClientConnection(ClientConnection connection) {
        connection.close();
    }

    private void closeServerSocket() {
        ServerSocket currentServerSocket = serverSocket;
        serverSocket = null;
        if (currentServerSocket != null) {
            try {
                currentServerSocket.close();
            } catch (IOException e) {
                Log.d(getLogTag(), "Could not close ServerSocket", e);
            }
        }
    }

    private void attachSocket(Socket socket, boolean outgoingConnection) throws IOException {
        ClientConnection connection =
                new ClientConnection(nextClientId++, socket, outgoingConnection);
        synchronized (connectionLock) {
            clientConnections.add(connection);
        }

        onClientConnected(connection, outgoingConnection);
        connection.readerThread = new Thread(() -> readLoop(connection));
        connection.readerThread.start();
    }

    /**
     * The next line without its line break, or null at the end of the stream. Throws when the line
     * is longer than {@link #MAX_LINE_LENGTH}, which ends the connection.
     */
    static String readLine(Reader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = reader.read()) != -1 && c != '\n') {
            if (line.length() == MAX_LINE_LENGTH) {
                throw new IOException("Received line is too long");
            }
            line.append((char) c);
        }
        return c == -1 && line.length() == 0 ? null : line.toString();
    }

    private void readLoop(ClientConnection connection) {
        try {
            while (!shuttingDown && !connection.isClosed()) {
                String response = readLine(connection.reader);
                if (response == null) {
                    break;
                }
                onLineReceived(connection, response);
            }
        } catch (IOException e) {
            if (!shuttingDown) {
                Log.d(getLogTag(), "Socket read failed", e);
                onSocketError(e);
            }
        } finally {
            boolean removed;
            synchronized (connectionLock) {
                removed = clientConnections.remove(connection);
            }
            connection.close();
            if (removed) {
                onClientDisconnected(connection, connection.outgoingConnection);
            }
        }
    }

    protected static class ClientConnection {
        public final int clientId;
        public final Socket socket;
        public final boolean outgoingConnection;
        private final BufferedWriter writer;
        private final BufferedReader reader;
        private Thread readerThread = null;
        private boolean closed = false;

        ClientConnection(int clientId, Socket socket, boolean outgoingConnection)
                throws IOException {
            this.clientId = clientId;
            this.socket = socket;
            this.outgoingConnection = outgoingConnection;
            writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream()));
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
        }

        synchronized void writeLine(String line) throws IOException {
            if (closed) {
                return;
            }
            writer.write(line + "\n");
            writer.flush();
        }

        synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }

        synchronized boolean isClosed() {
            return closed;
        }
    }
}
