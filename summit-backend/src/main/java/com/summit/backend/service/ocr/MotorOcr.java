package com.summit.backend.service.ocr;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import lombok.extern.slf4j.Slf4j;
import nu.pattern.OpenCV;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.RotatedRect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * OCR de certificados: lee los renglones de texto de una imagen, sin IA generativa y sin salir de la PC.
 *
 * <p>Usa los modelos PP-OCR de PaddleOCR en formato ONNX (los mismos que RapidOCR, medidos con 120 aptos de
 * prueba) y reproduce los pasos de RapidOCR en Java:</p>
 * <ol>
 *   <li><b>Detección</b> (modelo DB): marca dónde hay texto; los renglones salen de los contornos de esa marca.</li>
 *   <li><b>Recorte</b>: cada renglón se endereza con una transformación de perspectiva.</li>
 *   <li><b>Orientación</b>: un clasificador gira 180° los renglones que quedaron cabeza abajo.</li>
 *   <li><b>Reconocimiento</b> (modelo latino, con tildes y ñ): devuelve el texto y su confianza.</li>
 * </ol>
 * <p>ONNX Runtime ejecuta los modelos en el procesador; OpenCV hace el trabajo de imagen (escalar, contornos,
 * rectángulos rotados, perspectiva). Los modelos vienen dentro del backend (src/main/resources/ocr) y se cargan
 * la primera vez que se usan. Si algo falla al cargarlos (por ejemplo, falta la librería nativa), el OCR queda
 * deshabilitado y SUMMIT sigue usando solo el modelo de visión.</p>
 */
@Component
@Slf4j
public class MotorOcr {

    // Parámetros de RapidOCR (config.yaml), para que lea igual que en las mediciones.
    private static final int LADO_MIN = 30;             // la imagen se agranda si su lado menor es más chico
    private static final int LADO_MAX = 2000;           // y se achica si su lado mayor es más grande
    private static final int DETECCION_LADO_MIN = 736;  // la detección trabaja con el lado menor en al menos 736 px
    private static final double UMBRAL_PIXEL = 0.3;     // probabilidad de "acá hay texto" para marcar un píxel
    private static final double UMBRAL_CAJA = 0.5;      // probabilidad media mínima de un renglón detectado
    private static final double EXPANSION = 1.6;        // cuánto se agranda cada renglón (el modelo lo marca chico)
    private static final int MAX_CANDIDATOS = 1000;
    private static final int ALTO_RENGLON = 48;         // alto con que entra cada renglón al reconocimiento
    private static final int ANCHO_RECONOCIMIENTO = 320;
    private static final int ANCHO_ORIENTACION = 192;
    private static final double UMBRAL_GIRO = 0.9;      // seguridad mínima para girar un renglón 180°
    private static final double UMBRAL_TEXTO = 0.5;     // confianza mínima para quedarse con un renglón
    private static final int LOTE = 6;                  // renglones por pasada de los modelos
    private static final int SEPARACION_RENGLONES = 10; // px de diferencia en Y para considerar otro renglón

    private final boolean habilitado;
    private volatile Modelos modelos;   // se cargan la primera vez (volatile: visible entre hilos)
    private volatile String motivo;     // por qué no está disponible, si no lo está

    // Las tres sesiones de ONNX Runtime y el alfabeto del modelo de reconocimiento.
    private record Modelos(OrtEnvironment entorno, OrtSession deteccion, OrtSession orientacion,
                           OrtSession reconocimiento, List<String> caracteres) {
    }

    public MotorOcr(@Value("${summit.ocr.habilitado:true}") boolean habilitado) {
        this.habilitado = habilitado;
    }

    /** true si el OCR se puede usar (habilitado en la configuración y con los modelos cargados). */
    public boolean disponible() {
        return habilitado && cargar() != null;
    }

    /** Por qué el OCR no está disponible (null si lo está). */
    public String motivo() {
        if (!habilitado) {
            return "El OCR está deshabilitado en la configuración (summit.ocr.habilitado=false)";
        }
        return cargar() == null ? motivo : null;
    }

    /**
     * Lee los renglones de una imagen, de arriba hacia abajo y de izquierda a derecha.
     *
     * @return los renglones con texto y confianza de al menos 0,5, con su posición en la imagen original
     */
    public List<LineaOcr> leer(BufferedImage imagen) {
        Modelos m = cargar();
        if (m == null) {
            throw new IllegalStateException(motivo);
        }
        Mat original = aMat(imagen);
        int altoOriginal = original.rows(), anchoOriginal = original.cols();
        try {
            // PASO 1. Tamaño entre 30 y 2000 px por lado (múltiplos de 32), como RapidOCR.
            double[] razon = {1.0, 1.0};    // alto y ancho originales / alto y ancho escalados
            Mat img = dentroDeLimites(original, razon);
            // PASO 2. Un renglón suelto muy ancho y bajo se rellena arriba y abajo para que la detección lo vea.
            int relleno = rellenoVertical(img);
            if (relleno > 0) {
                Mat conRelleno = new Mat();
                Core.copyMakeBorder(img, conRelleno, relleno, relleno, 0, 0, Core.BORDER_CONSTANT, new Scalar(0, 0, 0));
                img = conRelleno;
            }
            // PASO 3. Detección: los cuatro vértices de cada renglón, ordenados como se lee.
            List<Point[]> cajas = ordenarComoSeLee(detectar(m, img));
            if (cajas.isEmpty()) {
                return List.of();
            }
            // PASO 4. Recorte enderezado de cada renglón + orientación.
            List<Mat> recortes = new ArrayList<>();
            for (Point[] caja : cajas) {
                recortes.add(recortar(img, caja));
            }
            orientar(m, recortes);
            // PASO 5. Reconocimiento del texto.
            List<Object[]> textos = reconocer(m, recortes);
            // PASO 6. Posiciones en la imagen original y descarte de renglones vacíos o dudosos.
            List<LineaOcr> lineas = new ArrayList<>();
            for (int i = 0; i < cajas.size(); i++) {
                String texto = (String) textos.get(i)[0];
                double confianza = (double) textos.get(i)[1];
                if (texto.isBlank() || confianza < UMBRAL_TEXTO) {
                    continue;
                }
                double xMin = Double.MAX_VALUE, yMin = Double.MAX_VALUE, xMax = 0, yMax = 0;
                for (Point p : cajas.get(i)) {
                    double x = Math.min(Math.max(p.x * razon[1], 0), anchoOriginal);
                    double y = Math.min(Math.max((p.y - relleno) * razon[0], 0), altoOriginal);
                    xMin = Math.min(xMin, x);
                    yMin = Math.min(yMin, y);
                    xMax = Math.max(xMax, x);
                    yMax = Math.max(yMax, y);
                }
                lineas.add(new LineaOcr(texto, confianza, xMin, yMin, xMax, yMax));
            }
            return lineas;
        } catch (OrtException e) {
            throw new IllegalStateException("El OCR no pudo procesar la imagen: " + e.getMessage(), e);
        }
    }

    // ---------- Carga ----------

    private Modelos cargar() {
        if (!habilitado) {
            return null;
        }
        if (modelos == null && motivo == null) {
            synchronized (this) {
                if (modelos == null && motivo == null) {
                    try {
                        OpenCV.loadLocally();   // extrae y carga la librería nativa de OpenCV que trae el jar
                        OrtEnvironment entorno = OrtEnvironment.getEnvironment();
                        OrtSession.SessionOptions opciones = new OrtSession.SessionOptions();
                        OrtSession reconocimiento = entorno.createSession(leerRecurso("ocr/reconocimiento-latino.onnx"), opciones);
                        // El alfabeto del modelo (un carácter por renglón). Viene también dentro del .onnx (metadato
                        // "character"), pero ONNX Runtime para Java decodifica mal sus caracteres fuera del rango
                        // básico de Unicode y el resto queda corrido: por eso se lee de un archivo UTF-8 aparte.
                        // CTC suma el "blanco" al principio y el espacio al final.
                        String alfabeto = new String(leerRecurso("ocr/alfabeto-latino.txt"), java.nio.charset.StandardCharsets.UTF_8);
                        List<String> caracteres = new ArrayList<>();
                        caracteres.add("");
                        // \r?\n: el archivo puede llegar con saltos de Windows si Git los convirtió (ninguno de los
                        // caracteres del alfabeto es \r). split descarta el renglón vacío final.
                        caracteres.addAll(Arrays.asList(alfabeto.split("\\r?\\n")));
                        caracteres.add(" ");
                        modelos = new Modelos(entorno,
                                entorno.createSession(leerRecurso("ocr/deteccion.onnx"), opciones),
                                entorno.createSession(leerRecurso("ocr/orientacion.onnx"), opciones),
                                reconocimiento, caracteres);
                        log.info("OCR listo: {} caracteres en el modelo de reconocimiento", caracteres.size());
                    } catch (Exception | UnsatisfiedLinkError e) {
                        // UnsatisfiedLinkError: no se pudo cargar una librería nativa (OpenCV u ONNX Runtime)
                        motivo = "No se pudo iniciar el OCR: " + e.getMessage();
                        log.warn(motivo, e);
                    }
                }
            }
        }
        return modelos;
    }

    private static byte[] leerRecurso(String ruta) throws IOException {
        try (InputStream entrada = new ClassPathResource(ruta).getInputStream()) {
            return entrada.readAllBytes();
        }
    }

    // ---------- Imagen ----------

    /**
     * Lee una foto (JPG, PNG o WEBP). Java no sabe leer WEBP: en ese caso la decodifica OpenCV.
     *
     * @return la imagen, o null si no se pudo leer
     */
    public static BufferedImage decodificar(byte[] contenido) {
        try {
            BufferedImage imagen = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(contenido));
            if (imagen != null) {
                return imagen;
            }
            OpenCV.loadLocally();
            Mat bgr = org.opencv.imgcodecs.Imgcodecs.imdecode(new org.opencv.core.MatOfByte(contenido),
                    org.opencv.imgcodecs.Imgcodecs.IMREAD_COLOR);
            if (bgr.empty()) {
                return null;
            }
            BufferedImage resultado = new BufferedImage(bgr.cols(), bgr.rows(), BufferedImage.TYPE_3BYTE_BGR);
            bgr.get(0, 0, ((DataBufferByte) resultado.getRaster().getDataBuffer()).getData());
            return resultado;
        } catch (IOException | RuntimeException | UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** La misma imagen con su lado mayor en {@code maxLado} px como máximo (interpolación bilineal). */
    public static BufferedImage achicar(BufferedImage imagen, int maxLado) {
        int lado = Math.max(imagen.getWidth(), imagen.getHeight());
        if (lado <= maxLado) {
            return imagen;
        }
        double escala = (double) maxLado / lado;
        BufferedImage chica = new BufferedImage((int) (imagen.getWidth() * escala), (int) (imagen.getHeight() * escala),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = chica.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(imagen, 0, 0, chica.getWidth(), chica.getHeight(), null);
        g.dispose();
        return chica;
    }

    // BufferedImage → Mat de OpenCV en BGR (el orden de colores con que se entrenaron los modelos).
    // Se pinta sobre blanco: una imagen con transparencia no queda con el fondo negro.
    private static Mat aMat(BufferedImage imagen) {
        BufferedImage bgr = new BufferedImage(imagen.getWidth(), imagen.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = bgr.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, imagen.getWidth(), imagen.getHeight());
        g.drawImage(imagen, 0, 0, null);
        g.dispose();
        Mat mat = new Mat(imagen.getHeight(), imagen.getWidth(), CvType.CV_8UC3);
        mat.put(0, 0, ((DataBufferByte) bgr.getRaster().getDataBuffer()).getData());
        return mat;
    }

    // Python redondea al par más cercano (round(2.5) = 2): Math.rint hace lo mismo, así las medidas coinciden.
    private static int multiploDe32(double valor) {
        return (int) (Math.rint(valor / 32) * 32);
    }

    private static Mat dentroDeLimites(Mat img, double[] razon) {
        int alto = img.rows(), ancho = img.cols();
        Mat resultado = img;
        if (Math.max(alto, ancho) > LADO_MAX) {
            double r = (double) LADO_MAX / Math.max(alto, ancho);
            resultado = escalar(img, multiploDe32((int) (ancho * r)), multiploDe32((int) (alto * r)));
            razon[0] = (double) alto / resultado.rows();
            razon[1] = (double) ancho / resultado.cols();
        }
        alto = resultado.rows();
        ancho = resultado.cols();
        if (Math.min(alto, ancho) < LADO_MIN) {
            double r = (double) LADO_MIN / Math.min(alto, ancho);
            int altoOriginal = (int) Math.round(alto * razon[0]), anchoOriginal = (int) Math.round(ancho * razon[1]);
            resultado = escalar(resultado, multiploDe32((int) (ancho * r)), multiploDe32((int) (alto * r)));
            razon[0] = (double) altoOriginal / resultado.rows();
            razon[1] = (double) anchoOriginal / resultado.cols();
        }
        return resultado;
    }

    private static int rellenoVertical(Mat img) {
        int alto = img.rows(), ancho = img.cols();
        if (alto <= LADO_MIN || (double) ancho / alto > 8) {
            int nuevoAlto = Math.max(ancho / 8, LADO_MIN) * 2;
            return Math.abs(nuevoAlto - alto) / 2;
        }
        return 0;
    }

    private static Mat escalar(Mat img, int ancho, int alto) {
        Mat salida = new Mat();
        Imgproc.resize(img, salida, new Size(ancho, alto), 0, 0, Imgproc.INTER_LINEAR);
        return salida;
    }

    // Píxeles BGR (0 a 255) → valores entre -1 y 1, canal por canal (formato NCHW de los modelos).
    private static void normalizar(Mat img, float[] destino, int desde, int altoTensor, int anchoTensor) {
        int alto = img.rows(), ancho = img.cols();
        byte[] pixeles = new byte[alto * ancho * 3];
        img.get(0, 0, pixeles);
        int plano = altoTensor * anchoTensor;
        for (int y = 0; y < alto; y++) {
            for (int x = 0; x < ancho; x++) {
                int p = (y * ancho + x) * 3;
                for (int c = 0; c < 3; c++) {
                    destino[desde + c * plano + y * anchoTensor + x] = ((pixeles[p + c] & 0xFF) / 255f - 0.5f) / 0.5f;
                }
            }
        }
    }

    // ---------- Detección (DB) ----------

    private static List<Point[]> detectar(Modelos m, Mat img) throws OrtException {
        int alto = img.rows(), ancho = img.cols();
        double r = Math.min(alto, ancho) < DETECCION_LADO_MIN ? (double) DETECCION_LADO_MIN / Math.min(alto, ancho) : 1.0;
        int altoDet = multiploDe32((int) (alto * r)), anchoDet = multiploDe32((int) (ancho * r));
        if (altoDet <= 0 || anchoDet <= 0) {
            return List.of();
        }
        Mat escalada = escalar(img, anchoDet, altoDet);
        float[] entrada = new float[3 * altoDet * anchoDet];
        normalizar(escalada, entrada, 0, altoDet, anchoDet);
        float[] prob;
        try (OnnxTensor tensor = OnnxTensor.createTensor(m.entorno(), FloatBuffer.wrap(entrada), new long[]{1, 3, altoDet, anchoDet});
             OrtSession.Result resultado = m.deteccion().run(Map.of(m.deteccion().getInputNames().iterator().next(), tensor))) {
            FloatBuffer salida = ((OnnxTensor) resultado.get(0)).getFloatBuffer();
            prob = new float[salida.remaining()];
            salida.get(prob);
        }
        // Mapa de probabilidad y máscara de "texto" (> 0,3), engrosada 1 px para unir letras sueltas.
        Mat mapa = new Mat(altoDet, anchoDet, CvType.CV_32F);
        mapa.put(0, 0, prob);
        byte[] marcas = new byte[prob.length];
        for (int i = 0; i < prob.length; i++) {
            marcas[i] = (byte) (prob[i] > UMBRAL_PIXEL ? 1 : 0);
        }
        Mat mascara = new Mat(altoDet, anchoDet, CvType.CV_8U);
        mascara.put(0, 0, marcas);
        Imgproc.dilate(mascara, mascara, Mat.ones(2, 2, CvType.CV_8U));
        List<MatOfPoint> contornos = new ArrayList<>();
        Imgproc.findContours(mascara, contornos, new Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE);

        List<Point[]> cajas = new ArrayList<>();
        for (int i = 0; i < Math.min(contornos.size(), MAX_CANDIDATOS); i++) {
            RotatedRect rect = Imgproc.minAreaRect(new MatOfPoint2f(contornos.get(i).toArray()));
            if (Math.min(rect.size.width, rect.size.height) < 3) {
                continue;
            }
            Point[] puntos = cajaMinima(rect);
            if (puntajeRapido(mapa, puntos) < UMBRAL_CAJA) {
                continue;
            }
            // Se agranda el rectángulo: distancia = área × 1,6 / perímetro (lo que hace RapidOCR con pyclipper)
            double distancia = area(puntos) * EXPANSION / perimetro(puntos);
            RotatedRect agrandado = new RotatedRect(rect.center,
                    new Size(rect.size.width + 2 * distancia, rect.size.height + 2 * distancia), rect.angle);
            if (Math.min(agrandado.size.width, agrandado.size.height) < 5) {
                continue;
            }
            Point[] caja = cajaMinima(agrandado);
            for (Point p : caja) {
                // De coordenadas del mapa a coordenadas de la imagen (redondeo al par, como numpy)
                p.x = Math.min(Math.max(Math.rint(p.x / anchoDet * ancho), 0), ancho);
                p.y = Math.min(Math.max(Math.rint(p.y / altoDet * alto), 0), alto);
            }
            caja = ordenarHorario(caja);
            for (Point p : caja) {
                p.x = (int) Math.min(Math.max(p.x, 0), ancho - 1);
                p.y = (int) Math.min(Math.max(p.y, 0), alto - 1);
            }
            if ((int) distanciaEntre(caja[0], caja[1]) <= 3 || (int) distanciaEntre(caja[0], caja[3]) <= 3) {
                continue;
            }
            cajas.add(caja);
        }
        return cajas;
    }

    // Los 4 vértices de un rectángulo rotado en el orden de RapidOCR (get_mini_boxes).
    private static Point[] cajaMinima(RotatedRect rect) {
        Point[] p = new Point[4];
        rect.points(p);
        Arrays.sort(p, Comparator.comparingDouble(q -> q.x));
        int i1, i2, i3, i4;
        if (p[1].y > p[0].y) {
            i1 = 0;
            i4 = 1;
        } else {
            i1 = 1;
            i4 = 0;
        }
        if (p[3].y > p[2].y) {
            i2 = 2;
            i3 = 3;
        } else {
            i2 = 3;
            i3 = 2;
        }
        return new Point[]{p[i1].clone(), p[i2].clone(), p[i3].clone(), p[i4].clone()};
    }

    // Probabilidad media de "texto" dentro del rectángulo (box_score_fast).
    private static double puntajeRapido(Mat mapa, Point[] caja) {
        int alto = mapa.rows(), ancho = mapa.cols();
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Point p : caja) {
            minX = Math.min(minX, p.x);
            maxX = Math.max(maxX, p.x);
            minY = Math.min(minY, p.y);
            maxY = Math.max(maxY, p.y);
        }
        int x0 = (int) Math.min(Math.max(Math.floor(minX), 0), ancho - 1);
        int x1 = (int) Math.min(Math.max(Math.ceil(maxX), 0), ancho - 1);
        int y0 = (int) Math.min(Math.max(Math.floor(minY), 0), alto - 1);
        int y1 = (int) Math.min(Math.max(Math.ceil(maxY), 0), alto - 1);
        Mat mascara = Mat.zeros(y1 - y0 + 1, x1 - x0 + 1, CvType.CV_8U);
        Point[] desplazados = new Point[4];
        for (int i = 0; i < 4; i++) {
            desplazados[i] = new Point((int) (caja[i].x - x0), (int) (caja[i].y - y0));
        }
        Imgproc.fillPoly(mascara, List.of(new MatOfPoint(desplazados)), new Scalar(1));
        return Core.mean(mapa.submat(y0, y1 + 1, x0, x1 + 1), mascara).val[0];
    }

    private static double area(Point[] p) {
        double suma = 0;
        for (int i = 0; i < p.length; i++) {
            Point a = p[i], b = p[(i + 1) % p.length];
            suma += a.x * b.y - b.x * a.y;
        }
        return Math.abs(suma) / 2;
    }

    private static double perimetro(Point[] p) {
        double suma = 0;
        for (int i = 0; i < p.length; i++) {
            suma += distanciaEntre(p[i], p[(i + 1) % p.length]);
        }
        return suma;
    }

    private static double distanciaEntre(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    // Arriba-izquierda, arriba-derecha, abajo-derecha, abajo-izquierda (order_points_clockwise).
    private static Point[] ordenarHorario(Point[] p) {
        Point[] porX = p.clone();
        Arrays.sort(porX, Comparator.comparingDouble(q -> q.x));
        Point[] izquierda = {porX[0], porX[1]}, derecha = {porX[2], porX[3]};
        Arrays.sort(izquierda, Comparator.comparingDouble(q -> q.y));
        Arrays.sort(derecha, Comparator.comparingDouble(q -> q.y));
        return new Point[]{izquierda[0], derecha[0], derecha[1], izquierda[1]};
    }

    // De arriba hacia abajo y, dentro de un mismo renglón (menos de 10 px de diferencia), de izquierda a derecha.
    private static List<Point[]> ordenarComoSeLee(List<Point[]> cajas) {
        List<Point[]> porY = new ArrayList<>(cajas);
        porY.sort(Comparator.comparingDouble(c -> c[0].y));   // sort de Java: estable, como argsort(kind="stable")
        int[] renglon = new int[porY.size()];
        for (int i = 1; i < porY.size(); i++) {
            renglon[i] = renglon[i - 1] + (porY.get(i)[0].y - porY.get(i - 1)[0].y >= SEPARACION_RENGLONES ? 1 : 0);
        }
        List<Integer> orden = new ArrayList<>();
        for (int i = 0; i < porY.size(); i++) {
            orden.add(i);
        }
        orden.sort(Comparator.<Integer>comparingInt(i -> renglon[i]).thenComparingDouble(i -> porY.get(i)[0].x));
        List<Point[]> resultado = new ArrayList<>();
        for (int i : orden) {
            resultado.add(porY.get(i));
        }
        return resultado;
    }

    // ---------- Recorte y orientación ----------

    // El renglón enderezado: la caja (que puede estar torcida) se lleva a un rectángulo derecho.
    private static Mat recortar(Mat img, Point[] caja) {
        int ancho = (int) Math.max(distanciaEntre(caja[0], caja[1]), distanciaEntre(caja[2], caja[3]));
        int alto = (int) Math.max(distanciaEntre(caja[0], caja[3]), distanciaEntre(caja[1], caja[2]));
        MatOfPoint2f origen = new MatOfPoint2f(caja);
        MatOfPoint2f destino = new MatOfPoint2f(new Point(0, 0), new Point(ancho, 0), new Point(ancho, alto), new Point(0, alto));
        Mat transformacion = Imgproc.getPerspectiveTransform(origen, destino);
        Mat recorte = new Mat();
        Imgproc.warpPerspective(img, recorte, transformacion, new Size(ancho, alto), Imgproc.INTER_CUBIC,
                Core.BORDER_REPLICATE, new Scalar(0, 0, 0));
        if ((double) recorte.rows() / recorte.cols() >= 1.5) {
            // Un renglón vertical se acuesta (np.rot90: 90° en sentido antihorario)
            Core.rotate(recorte, recorte, Core.ROTATE_90_COUNTERCLOCKWISE);
        }
        return recorte;
    }

    // Índices de los recortes ordenados de más angosto a más ancho (así cada lote tiene anchos parecidos).
    private static List<Integer> porProporcion(List<Mat> recortes) {
        List<Integer> orden = new ArrayList<>();
        for (int i = 0; i < recortes.size(); i++) {
            orden.add(i);
        }
        orden.sort(Comparator.comparingDouble(i -> (double) recortes.get(i).cols() / recortes.get(i).rows()));
        return orden;
    }

    private static void orientar(Modelos m, List<Mat> recortes) throws OrtException {
        List<Integer> orden = porProporcion(recortes);
        int plano = ALTO_RENGLON * ANCHO_ORIENTACION;
        for (int desde = 0; desde < orden.size(); desde += LOTE) {
            int cantidad = Math.min(LOTE, orden.size() - desde);
            float[] entrada = new float[cantidad * 3 * plano];
            for (int k = 0; k < cantidad; k++) {
                Mat recorte = recortes.get(orden.get(desde + k));
                double razon = (double) recorte.cols() / recorte.rows();
                int ancho = (int) Math.min(Math.ceil(ALTO_RENGLON * razon), ANCHO_ORIENTACION);
                normalizar(escalar(recorte, ancho, ALTO_RENGLON), entrada, k * 3 * plano, ALTO_RENGLON, ANCHO_ORIENTACION);
            }
            try (OnnxTensor tensor = OnnxTensor.createTensor(m.entorno(), FloatBuffer.wrap(entrada),
                    new long[]{cantidad, 3, ALTO_RENGLON, ANCHO_ORIENTACION});
                 OrtSession.Result resultado = m.orientacion().run(Map.of(m.orientacion().getInputNames().iterator().next(), tensor))) {
                FloatBuffer prob = ((OnnxTensor) resultado.get(0)).getFloatBuffer();
                for (int k = 0; k < cantidad; k++) {
                    float derecho = prob.get(k * 2), invertido = prob.get(k * 2 + 1);
                    if (invertido > derecho && invertido > UMBRAL_GIRO) {
                        Mat recorte = recortes.get(orden.get(desde + k));
                        Core.rotate(recorte, recorte, Core.ROTATE_180);
                    }
                }
            }
        }
    }

    // ---------- Reconocimiento (CTC) ----------

    // Devuelve, para cada recorte en su orden original, {texto, confianza}.
    private static List<Object[]> reconocer(Modelos m, List<Mat> recortes) throws OrtException {
        Object[][] resultados = new Object[recortes.size()][];
        List<Integer> orden = porProporcion(recortes);
        for (int desde = 0; desde < orden.size(); desde += LOTE) {
            int cantidad = Math.min(LOTE, orden.size() - desde);
            // El ancho del lote = el del renglón más ancho (como mínimo 320 px de ancho por 48 de alto)
            double maxRazon = (double) ANCHO_RECONOCIMIENTO / ALTO_RENGLON;
            for (int k = 0; k < cantidad; k++) {
                Mat r = recortes.get(orden.get(desde + k));
                maxRazon = Math.max(maxRazon, (double) r.cols() / r.rows());
            }
            int anchoLote = (int) (ALTO_RENGLON * maxRazon);
            int plano = ALTO_RENGLON * anchoLote;
            float[] entrada = new float[cantidad * 3 * plano];   // el relleno queda en 0 (gris medio normalizado)
            for (int k = 0; k < cantidad; k++) {
                Mat recorte = recortes.get(orden.get(desde + k));
                double razon = (double) recorte.cols() / recorte.rows();
                int ancho = (int) Math.min(Math.ceil(ALTO_RENGLON * razon), anchoLote);
                normalizar(escalar(recorte, ancho, ALTO_RENGLON), entrada, k * 3 * plano, ALTO_RENGLON, anchoLote);
            }
            try (OnnxTensor tensor = OnnxTensor.createTensor(m.entorno(), FloatBuffer.wrap(entrada),
                    new long[]{cantidad, 3, ALTO_RENGLON, anchoLote});
                 OrtSession.Result resultado = m.reconocimiento().run(
                         Map.of(m.reconocimiento().getInputNames().iterator().next(), tensor))) {
                OnnxTensor salida = (OnnxTensor) resultado.get(0);
                long[] forma = salida.getInfo().getShape();   // [lote, pasos, caracteres]
                int pasos = (int) forma[1], clases = (int) forma[2];
                if (clases != m.caracteres().size()) {
                    log.warn("El modelo de reconocimiento devuelve {} clases y el alfabeto tiene {}", clases, m.caracteres().size());
                }
                FloatBuffer prob = salida.getFloatBuffer();
                for (int k = 0; k < cantidad; k++) {
                    resultados[orden.get(desde + k)] = decodificar(prob, k * pasos * clases, pasos, clases, m.caracteres());
                }
            }
        }
        return Arrays.asList(resultados);
    }

    // CTC voraz: el carácter más probable en cada paso, sin repetidos seguidos ni el "blanco" (índice 0).
    // La confianza es el promedio de las probabilidades de los caracteres que quedaron.
    private static Object[] decodificar(FloatBuffer prob, int desde, int pasos, int clases, List<String> caracteres) {
        StringBuilder texto = new StringBuilder();
        double suma = 0;
        int usados = 0, anterior = -1;
        for (int t = 0; t < pasos; t++) {
            int mejor = 0;
            float mejorProb = -Float.MAX_VALUE;
            for (int c = 0; c < clases; c++) {
                float p = prob.get(desde + t * clases + c);
                if (p > mejorProb) {
                    mejorProb = p;
                    mejor = c;
                }
            }
            if (mejor != 0 && mejor != anterior) {
                texto.append(mejor < caracteres.size() ? caracteres.get(mejor) : "");
                suma += Math.round(mejorProb * 1e5) / 1e5;
                usados++;
            }
            anterior = mejor;
        }
        return new Object[]{texto.toString(), usados == 0 ? 0.0 : suma / usados};
    }
}
