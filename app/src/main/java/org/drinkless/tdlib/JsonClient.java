package org.drinkless.tdlib;

// JNI names and signatures must match libtdjsonjava.
public final class JsonClient {
  static {
    System.loadLibrary("tdjsonjava");
  }

  public native int createClientId();

  public native void send(int clientId, String request);

  public native String receive(double timeout);

  public native String execute(String request);

  public interface LogMessageHandler {
    void onLogMessage(int level, String message);
  }

  public native void setLogMessageHandler(int level, LogMessageHandler handler);
}
