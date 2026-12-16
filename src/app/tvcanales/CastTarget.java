package app.tvcanales;

/**
 * Un aparato al que se le puede mandar video: un Chromecast (CastClient) o una TV común con DLNA (DlnaClient).
 * Los avisos salen por CastClient.Listener y llegan en hilos propios.
 */
public interface CastTarget {

    /** Conecta en segundo plano. El resultado llega por Listener (onReady u onClosed). */
    void start();

    boolean isReady();

    /** Dirección propia que usa para hablar con el aparato (es la que él puede alcanzar). */
    String localAddress();

    /** Volumen de 0 a 1, o -1 si no se sabe / no se puede controlar. */
    float volume();

    /** Carga un video en vivo. */
    void load(String url, String contentType, String title);

    void setVolume(float level);

    /** Termina la reproducción y la conexión. No avisa por onClosed (lo pidió quien llama). */
    void stop();

    /** Corta la conexión sin avisar a nadie. */
    void shutdown();
}
