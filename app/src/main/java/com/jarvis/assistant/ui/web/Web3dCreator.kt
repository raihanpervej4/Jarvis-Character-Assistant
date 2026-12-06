package com.jarvis.assistant.ui.web

import android.content.Context
import java.io.File

/**
 * Generates interactive Three.js 3D websites offline using the bundled `three.min.js` asset.
 */
object Web3dCreator {

    fun generate3dWebsiteFile(
        context: Context,
        rawTopic: String,
        theme: String = "cyber"
    ): File {
        val topic = rawTopic.trim().ifBlank { "MYRA AI Studio" }
        val escapedTitle = topic
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        val (primaryHex, secondaryHex, bgHex) = when (theme.lowercase()) {
            "flame", "fire", "red" -> Triple("#fb923c", "#f43f5e", "#12070d")
            "gold", "luxury" -> Triple("#facc15", "#f59e0b", "#100c05")
            "emerald", "nature" -> Triple("#34d399", "#06b6d4", "#051411")
            else -> Triple("#38bdf8", "#818cf8", "#060b18")
        }

        val threeJsScript = try {
            context.applicationContext.assets.open("three.min.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }

        val html = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=no" />
<title>$escapedTitle — 3D Web Experience</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; font-family: system-ui, -apple-system, sans-serif; }
  html, body { width: 100%; height: 100%; overflow: hidden; background: $bgHex; color: #fff; }
  canvas { position: fixed; inset: 0; width: 100%; height: 100%; display: block; touch-action: none; }
  .hud {
    position: fixed; inset: 0; pointer-events: none;
    display: flex; flex-direction: column; justify-content: space-between;
    padding: 22px 18px;
  }
  .card {
    pointer-events: auto;
    background: rgba(12, 18, 38, 0.58);
    backdrop-filter: blur(14px);
    -webkit-backdrop-filter: blur(14px);
    border: 1px solid rgba(255,255,255,0.18);
    border-radius: 20px;
    padding: 16px 18px;
    box-shadow: 0 12px 32px rgba(0,0,0,0.45);
  }
  .tag { font-size: 11px; letter-spacing: 2px; color: $primaryHex; font-weight: 700; text-transform: uppercase; }
  h1 { font-size: 24px; margin-top: 6px; background: linear-gradient(135deg, #fff, $primaryHex, $secondaryHex); -webkit-background-clip: text; color: transparent; }
  p { margin-top: 6px; font-size: 13px; color: #cbd5e1; line-height: 1.45; }
  .controls { display: flex; gap: 10px; margin-top: 12px; flex-wrap: wrap; }
  button {
    border: none; border-radius: 12px; padding: 10px 14px; font-weight: 700; font-size: 12px; color: #fff;
    background: linear-gradient(135deg, $primaryHex, $secondaryHex); cursor: pointer;
    box-shadow: 0 4px 0 rgba(0,0,0,0.35);
  }
  button:active { transform: translateY(2px); }
</style>
</head>
<body>
<script>
$threeJsScript
</script>
<div class="hud">
  <div class="card">
    <div class="tag">MYRA AI • Voice-Generated 3D Web</div>
    <h1>$escapedTitle</h1>
    <p>Interactive 3D scene created live by voice command. Drag anywhere to orbit in 3D space.</p>
  </div>
  <div class="card">
    <div style="font-size:12px;color:#94a3b8;">Created by Raihan Sir • Interactive Three.js Engine</div>
    <div class="controls">
      <button onclick="switchShape()">Switch 3D Shape</button>
      <button onclick="boostSpin()">Turbo Spin</button>
      <button onclick="pulseGlow()">Pulse Energy</button>
    </div>
  </div>
</div>
<script>
(function(){
  if (typeof THREE === 'undefined') return;
  const scene = new THREE.Scene();
  const camera = new THREE.PerspectiveCamera(58, window.innerWidth / window.innerHeight, 0.1, 100);
  camera.position.z = 5.2;

  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.setSize(window.innerWidth, window.innerHeight);
  document.body.insertBefore(renderer.domElement, document.body.firstChild);

  const l1 = new THREE.PointLight("$primaryHex", 2.4, 30); l1.position.set(4, 5, 6); scene.add(l1);
  const l2 = new THREE.PointLight("$secondaryHex", 2.0, 30); l2.position.set(-5, -4, 4); scene.add(l2);
  scene.add(new THREE.AmbientLight(0xffffff, 0.45));

  const shapes = [
    new THREE.TorusKnotGeometry(1.15, 0.34, 120, 20),
    new THREE.IcosahedronGeometry(1.45, 1),
    new THREE.OctahedronGeometry(1.55, 2)
  ];
  let shapeIdx = 0;
  const mat = new THREE.MeshStandardMaterial({
    color: "$primaryHex",
    emissive: "$secondaryHex",
    emissiveIntensity: 0.35,
    metalness: 0.65,
    roughness: 0.22,
    wireframe: false
  });
  const mesh = new THREE.Mesh(shapes[0], mat);
  scene.add(mesh);

  const wireMat = new THREE.MeshBasicMaterial({ color: 0xffffff, wireframe: true, transparent: true, opacity: 0.22 });
  const wireMesh = new THREE.Mesh(shapes[0], wireMat);
  wireMesh.scale.set(1.14, 1.14, 1.14);
  scene.add(wireMesh);

  const starGeo = new THREE.BufferGeometry();
  const count = 420;
  const pos = new Float32Array(count * 3);
  for (let i = 0; i < count * 3; i++) pos[i] = (Math.random() - 0.5) * 18;
  starGeo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  const stars = new THREE.Points(starGeo, new THREE.PointsMaterial({ color: "$primaryHex", size: 0.06, transparent: true, opacity: 0.8 }));
  scene.add(stars);

  let spinSpeed = 0.012, dragging = false, px = 0, py = 0, targetRx = 0, targetRy = 0;
  window.switchShape = function() {
    shapeIdx = (shapeIdx + 1) % shapes.length;
    mesh.geometry = shapes[shapeIdx];
    wireMesh.geometry = shapes[shapeIdx];
  };
  window.boostSpin = function() { spinSpeed = spinSpeed > 0.03 ? 0.012 : 0.055; };
  window.pulseGlow = function() { mat.wireframe = !mat.wireframe; };

  renderer.domElement.addEventListener('pointerdown', e => { dragging = true; px = e.clientX; py = e.clientY; });
  window.addEventListener('pointerup', () => dragging = false);
  window.addEventListener('pointermove', e => {
    if (!dragging) return;
    targetRy += (e.clientX - px) * 0.008;
    targetRx += (e.clientY - py) * 0.008;
    px = e.clientX; py = e.clientY;
  });
  window.addEventListener('resize', () => {
    camera.aspect = window.innerWidth / window.innerHeight;
    camera.updateProjectionMatrix();
    renderer.setSize(window.innerWidth, window.innerHeight);
  });

  function animate() {
    requestAnimationFrame(animate);
    mesh.rotation.y += spinSpeed;
    mesh.rotation.x += spinSpeed * 0.55;
    mesh.rotation.y += (targetRy - mesh.rotation.y) * 0.05;
    mesh.rotation.x += (targetRx - mesh.rotation.x) * 0.05;
    wireMesh.rotation.copy(mesh.rotation);
    stars.rotation.y -= 0.0018;
    renderer.render(scene, camera);
  }
  animate();
})();
</script>
</body>
</html>
        """.trimIndent()

        val dir = File(context.applicationContext.filesDir, "websites")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, "site_3d_${System.currentTimeMillis()}.html")
        outFile.writeText(html)
        return outFile
    }
}
