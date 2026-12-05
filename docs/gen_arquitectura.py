#!/usr/bin/env python3
"""Genera el diagrama de arquitectura EFT de ExpressNow en dos formatos a partir
del mismo modelo: .drawio (editable en draw.io / Lucidchart) y .svg (para PNG)."""
import html
import sys
from xml.sax.saxutils import escape

W, H = 2000, 1275

# ---------------------------------------------------------------- estilos
C = {
    "aws":     ("#ffffff", "#232f3e"),
    "vpc":     ("#f4f9ff", "#147eba"),
    "swarm":   ("#eef6ff", "#2c6fbb"),
    "node":    ("#dbe9fb", "#2c6fbb"),
    "edge":    ("#fff4e5", "#d9822b"),
    "ms":      ("#e6f4ea", "#2e7d32"),
    "note":    ("#ffffff", "#9aa5b1"),
    "db":      ("#e8eefc", "#3b48cc"),
    "schema":  ("#ffffff", "#3b48cc"),
    "apigw":   ("#f5e8ff", "#8c4fff"),
    "sqs":     ("#fdeee6", "#e7157b"),
    "lambda":  ("#fff3e0", "#ed7100"),
    "sns":     ("#fde8ef", "#e7157b"),
    "cw":      ("#fde8ef", "#b0084d"),
    "deploy":  ("#f3f0ff", "#5a30b5"),
    "actor":   ("#ffffff", "#4a5568"),
    "ext":     ("#f7f7f7", "#718096"),
    "group":   ("#fafafa", "#a0aec0"),
    "gh":      ("#f6f8fa", "#24292f"),
    "legend":  ("#ffffff", "#cbd5e0"),
}
FLOW = {
    "sync":   ("#1f6feb", None),
    "async":  ("#e8590c", "8 5"),
    "data":   ("#2f9e44", None),
    "cicd":   ("#7048e8", None),
    "logs":   ("#868e96", "3 4"),
}

nodes = []   # (id, x, y, w, h, label, kind, opts)
edges = []   # (id, src, dst, points, label, flow)


def box(i, x, y, w, h, label, kind, **o):
    nodes.append((i, x, y, w, h, label, kind, o))


def arrow(i, src, dst, pts, label="", flow="sync"):
    edges.append((i, src, dst, pts, label, flow))


# ================================================================ MODELO
box("title", 20, 14, 1960, 56,
    "ExpressNow · Arquitectura cloud native desplegada (EFT JVY0101)|"
    "Plataforma de envíos de paquetes · 4 microservicios Spring Boot · AWS us-east-1 (AWS Academy Learner Lab)",
    "title")

# ---- Actores
box("actores", 20, 100, 240, 470, "Usuarios y clientes de la API", "group")
box("cliente", 40, 140, 200, 80, "Cliente|Web / app: solicita retiros y consulta el seguimiento", "actor")
box("transp", 40, 240, 200, 80, "Transportista|App: informa retirado, en ruta y entregado", "actor")
box("soporte", 40, 340, 200, 80, "Soporte|Panel interno: gestiona envíos y usuarios", "actor")
box("postman", 40, 440, 200, 100, "Postman · e2e.sh / e2e.ps1|Pruebas funcionales y de extremo a extremo", "actor")

# ---- CI/CD (GitHub)
box("dev", 20, 605, 240, 62, "Desarrollador|git: main · develop · feature/*", "gh")
box("github", 20, 705, 240, 70, "GitHub|repo expressnow-microservicios", "gh")
box("actions", 20, 815, 240, 265,
    "GitHub Actions · ci-cd.yml|"
    "1 · Build y test (Maven, 52 pruebas JUnit)\n"
    "2 · Calidad: hadolint, cfn-lint, shellcheck\n"
    "3 · Infra: CloudFormation (3 stacks)\n"
    "4 · Imágenes Docker → Amazon ECR\n"
    "5 · Despliegue en Swarm (SSH)\n"
    "6 · Prueba E2E vía API Gateway\n"
    "Trazabilidad: tag de imagen = commit", "gh", align="left")

# ---- AWS Cloud
box("aws", 290, 100, 1690, 1000, "AWS Cloud · región us-east-1", "aws")

box("apigw", 310, 230, 220, 190,
    "Amazon API Gateway|1 · recibe HTTPS + header x-api-key\nREST · stage prod · /{proxy+} ANY\nplan de uso: 50 req/s y cuota diaria\n2 · reenvía a :80 (Elastic IP) con header secreto X-Origin-Verify", "apigw")

box("vpc", 560, 130, 795, 735, "VPC por defecto · Security Groups", "vpc")
box("swarm", 580, 165, 755, 455,
    "Clúster Docker Swarm · stack «expressnow» · red overlay «backend»", "swarm")
box("mgr", 600, 200, 340, 48, "EC2 manager-1 (Leader)|t3.medium · AL2023 · Elastic IP · IMDSv2", "node")
box("wrk", 975, 200, 340, 48, "EC2 worker-1|t3.medium · AL2023 · LabInstanceProfile", "node")
box("edge", 600, 290, 160, 130,
    "edge (nginx) ×2|:80 malla ingress\nexige header\nX-Origin-Verify\nenruta /api/v1/*", "edge")
box("msu", 800, 280, 240, 95, "ms-usuarios :8081|×2 réplicas\nregistro, login BCrypt, direcciones", "ms")
box("mse", 1075, 280, 240, 95, "ms-envios :8082|×2 réplicas\nsolicitudes, costo, estados, historial", "ms")
box("mss", 800, 400, 240, 95, "ms-seguimiento :8084|×2 réplicas\neventos de tracking · PRODUCTOR SQS", "ms")
box("mst", 1075, 400, 240, 95, "ms-transportistas :8083|×2 réplicas\nflota, vehículos, asignaciones", "ms")
box("note", 600, 528, 715, 82,
    "Cada microservicio: Spring Boot 3.5 · Java 21 · Maven|"
    "capas Controller → Service → Repository (Spring Data JPA) → Model (@Entity, @OneToMany / @ManyToOne)\n"
    "imagen multi-stage JRE 21 Alpine · usuario no-root · healthcheck · Docker secrets (claves de BD)\n"
    "rolling update start-first + rollback automático · logs al driver awslogs",
    "note")

box("rds", 600, 660, 715, 180,
    "Amazon RDS for MySQL 8.4|db.t3.micro · cifrada · TLS obligatorio · Database per Service (un esquema y un usuario por microservicio)", "db",
    valign="top")
box("s1", 615, 745, 160, 70, "usuarios_db|usuarios\ndirecciones", "schema")
box("s2", 790, 745, 160, 70, "envios_db|envios · paquetes\nhistorial_estados", "schema")
box("s3", 965, 745, 160, 70, "transportistas_db|transportistas · vehiculos\nasignaciones", "schema")
box("s4", 1140, 745, 160, 70, "seguimiento_db|seguimientos\neventos_seguimiento", "schema")

box("srv", 1380, 130, 585, 515, "Mensajería asíncrona y serverless (FaaS)", "group")
box("sqs", 1400, 270, 240, 100, "Amazon SQS FIFO|expressnow-estados.fifo\nMessageGroupId = envío (orden)\ndeduplicación por evento · cifrada", "sqs")
box("dlq", 1400, 490, 240, 75, "SQS Dead Letter Queue|expressnow-estados-dlq.fifo", "sqs")
box("lambda", 1700, 270, 245, 100, "AWS Lambda|fn-notificaciones · Java 21\nCONSUMIDOR de la cola (7 · trigger SQS)\nlotes de 5 · ReportBatchItemFailures", "lambda")
box("sns", 1700, 420, 245, 70, "Amazon SNS|expressnow-notificaciones", "sns")
box("mail", 1700, 540, 245, 70, "Correo del cliente|\"Tu envío EXN-… fue entregado\"", "ext")

box("obs", 1380, 670, 585, 195, "Monitoreo · Amazon CloudWatch", "group")
box("alarm", 1400, 715, 250, 120, "CloudWatch Alarms|DLQ con mensajes\nerrores de la Lambda\n→ SNS expressnow-alertas", "cw")
box("logs", 1690, 715, 255, 120, "CloudWatch Logs|/expressnow/swarm (awslogs)\n/aws/lambda/fn-notificaciones\nlogs JSON estructurados", "cw")

box("dep", 310, 895, 1655, 190, "Servicios de despliegue (provisionados por el pipeline)", "group")
box("cfn", 330, 935, 330, 125,
    "AWS CloudFormation|01-swarm-nodos: EC2, SG, Elastic IP\n02-datos-rds: RDS (si no existe)\n03-serverless: SQS, DLQ, SNS, Lambda,\nalarmas y API Gateway", "deploy")
box("ecr", 700, 935, 300, 125, "Amazon ECR|expressnow/ms-* (4 repositorios)\ntag = commit · escaneo al publicar\nlos nodos descargan las imágenes", "deploy")
box("s3", 1040, 935, 260, 125, "Amazon S3|expressnow-artefactos\njar de la Lambda por commit\nacceso público bloqueado", "deploy")
box("iam", 1340, 935, 300, 125, "IAM (Learner Lab)|LabRole: Lambda\nLabInstanceProfile: nodos EC2\n(sin llaves en el código)", "deploy")
box("loc", 1680, 935, 265, 125, "Desarrollo local|docker-compose.yml:\nMySQL + 4 microservicios\n(Codespaces / Docker)", "ext")

# ---- Leyenda y flujos
box("flujos", 20, 1110, 1270, 150,
    "Flujos críticos|"
    "A · Solicitud de retiro: 1 → 2 → 3 → ms-envios → 4 ms-transportistas asigna (Circuit Breaker, fallback PENDIENTE_ASIGNACION) → 5 RDS\n"
    "B · Cambio de estado: 1 → 2 → 3 → ms-seguimiento → 5 RDS → 6 publica en SQS FIFO → 7 Lambda → 8 PATCH a ms-envios vía API Gateway\n"
    "       y 9 SNS → correo del cliente · si falla 3 veces → 10 DLQ → alarma\n"
    "C · Consulta de seguimiento: 1 → 2 → 3 → ms-seguimiento → 5 seguimiento_db\n"
    "D · CI/CD: a push → GitHub Actions (build, 52 pruebas, lint) → c CloudFormation → d imágenes en ECR → e docker stack deploy → prueba E2E",
    "legend", align="left", valign="top")
box("leyenda", 1310, 1110, 670, 150,
    "Leyenda|"
    " \n \n \n \n"
    "Seguridad: API key + plan de uso · header secreto API Gateway → nginx ·\n"
    "microservicios sin puertos públicos · Docker secrets · TLS a RDS ·\n"
    "cifrado en reposo (RDS, SQS, EBS) · IMDSv2 · SG solo entre nodos",
    "legend", align="left", valign="top")
legend_lines = [("sync", 1325, 1152, "síncrono HTTP/REST"), ("async", 1650, 1152, "asíncrono (eventos, cola)"),
                ("data", 1325, 1170, "datos JDBC/TLS"), ("cicd", 1650, 1170, "CI/CD y despliegue"),
                ("logs", 1325, 1188, "logs y monitoreo")]

# ================================================================ FLECHAS
arrow("e1", "actores", "apigw", [(260, 325), (310, 325)], "1", "sync")
arrow("e2", "apigw", "edge", [(530, 380), (600, 380)], "2", "sync")
arrow("e3a", "edge", "msu", [(760, 327), (800, 327)], "3", "sync")
arrow("e3b", "edge", "mss", [(760, 400), (780, 400), (780, 447), (800, 447)], "", "sync")
arrow("e3c", "edge", "mse", [(700, 290), (700, 266), (1195, 266), (1195, 280)], "3 · /api/v1/* (DNS de Swarm, balanceo)", "sync")
arrow("e3d", "edge", "mst", [(700, 290), (700, 266), (1058, 266), (1058, 447), (1075, 447)], "", "sync")
arrow("e4", "mse", "mst", [(1195, 375), (1195, 400)], "4 · REST + CB", "sync")
arrow("e5", "swarm", "rds", [(957, 620), (957, 660)], "5 · JDBC/TLS (HikariCP)", "data")
arrow("e6", "mss", "sqs", [(920, 495), (920, 522), (1362, 522), (1362, 320), (1400, 320)], "6 · EstadoEnvioActualizado", "async")
arrow("e7", "sqs", "lambda", [(1640, 320), (1700, 320)], "7", "async")
arrow("e8", "lambda", "apigw", [(1822, 270), (1822, 86), (420, 86), (420, 230)],
      "8 · PATCH /api/v1/envios/{id}/estado vía API Gateway (x-api-key) → sincroniza ms-envios", "sync")
arrow("e9", "lambda", "sns", [(1822, 370), (1822, 420)], "9 · Publish", "async")
arrow("e9b", "sns", "mail", [(1822, 490), (1822, 540)], "email", "async")
arrow("e10", "sqs", "dlq", [(1520, 370), (1520, 490)], "10 · 3 intentos fallidos", "async")
arrow("e11", "dlq", "alarm", [(1520, 565), (1520, 715)], "", "logs")
arrow("e12", "lambda", "logs", [(1945, 335), (1957, 335), (1957, 775), (1945, 775)], "", "logs")
arrow("e13", "swarm", "logs", [(1335, 600), (1370, 600), (1370, 655), (1780, 655), (1780, 715)], "logs (awslogs)", "logs")
arrow("c1", "dev", "github", [(140, 667), (140, 705)], "a · git push", "cicd")
arrow("c2", "github", "actions", [(140, 775), (140, 815)], "dispara", "cicd")
arrow("c3", "actions", "cfn", [(260, 990), (330, 990)], "c", "cicd")
arrow("c4", "actions", "ecr", [(260, 1070), (285, 1070), (285, 1075), (850, 1075), (850, 1060)], "d · docker push", "cicd")
arrow("c5", "actions", "swarm", [(260, 880), (572, 880), (572, 580), (580, 580)], "e · SSH: docker stack deploy", "cicd")
arrow("c6", "ecr", "vpc", [(960, 935), (960, 865)], "pull de imágenes", "cicd")


# ================================================================ SALIDA SVG
def split(label):
    if "|" in label:
        t, b = label.split("|", 1)
    else:
        t, b = label, ""
    return t, [l for l in b.split("\n")] if b else []


GROUPS = {"aws", "vpc", "swarm", "group", "title"}


def svg():
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" '
         'font-family="DejaVu Sans, Helvetica, Arial, sans-serif">',
         '<defs>']
    for k, (col, _) in FLOW.items():
        o.append(f'<marker id="m-{k}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" '
                 f'orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="{col}"/></marker>')
    o.append('</defs><rect width="100%" height="100%" fill="#ffffff"/>')
    for (i, x, y, w, h, label, kind, opt) in nodes:
        t, lines = split(label)
        if kind == "title":
            o.append(f'<text x="{x}" y="{y+24}" font-size="26" font-weight="bold" fill="#1a202c">{escape(t)}</text>')
            o.append(f'<text x="{x}" y="{y+48}" font-size="15" fill="#4a5568">{escape(lines[0])}</text>')
            continue
        fill, stroke = C[kind]
        dash = ' stroke-dasharray="6 4"' if kind in ("group", "ext") else ""
        sw = 2.2 if kind in ("aws", "vpc", "swarm") else 1.5
        r = 4 if kind in ("aws", "vpc", "group") else 8
        o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"{dash}/>')
        if kind in GROUPS:
            o.append(f'<text x="{x+12}" y="{y+20}" font-size="15" font-weight="bold" fill="{stroke}">{escape(t)}</text>')
            continue
        left = opt.get("align") == "left"
        fsz = 12
        maxc = int((w - 18) / (fsz * 0.6))
        wrapped = []
        for l in lines:
            if left or len(l) <= maxc:
                wrapped.append(l); continue
            cur = ""
            for word in l.split(" "):
                if len(cur) + len(word) + 1 > maxc and cur:
                    wrapped.append(cur); cur = word
                else:
                    cur = (cur + " " + word).strip()
            wrapped.append(cur)
        lines = wrapped
        fs_t, fs_b, lh = (14, 12, 16)
        if kind in ("note",):
            fs_t, fs_b, lh = (12, 12, 16)
        total = lh + len(lines) * lh
        if opt.get("valign") == "top":
            ty = y + 22
        else:
            ty = y + (h - total) / 2 + lh - 3
        if left:
            o.append(f'<text x="{x+12}" y="{ty}" font-size="{fs_t}" font-weight="bold" fill="#1a202c">{escape(t)}</text>')
            for k, l in enumerate(lines):
                o.append(f'<text x="{x+12}" y="{ty + (k+1)*lh + 2}" font-size="{fs_b}" fill="#2d3748" xml:space="preserve">{escape(l)}</text>')
        else:
            cx = x + w / 2
            o.append(f'<text x="{cx}" y="{ty}" font-size="{fs_t}" font-weight="bold" fill="#1a202c" text-anchor="middle">{escape(t)}</text>')
            for k, l in enumerate(lines):
                o.append(f'<text x="{cx}" y="{ty + (k+1)*lh}" font-size="{fs_b}" fill="#2d3748" text-anchor="middle">{escape(l)}</text>')
    for (i, s, d, pts, label, flow) in edges:
        col, dash = FLOW[flow]
        da = f' stroke-dasharray="{dash}"' if dash else ""
        p = " ".join(f"{a},{b}" for a, b in pts)
        o.append(f'<polyline points="{p}" fill="none" stroke="{col}" stroke-width="2.2"{da} marker-end="url(#m-{flow})"/>')
        if label:
            # etiqueta en el tramo más largo
            segs = list(zip(pts, pts[1:]))
            (x1, y1), (x2, y2) = max(segs, key=lambda sg: abs(sg[0][0]-sg[1][0]) + abs(sg[0][1]-sg[1][1]))
            mx, my = (x1 + x2) / 2, (y1 + y2) / 2
            tw = len(label) * 6.6 + 10
            if y1 == y2:   # horizontal: etiqueta encima
                lx, ly = mx, my - 8
            else:          # vertical: etiqueta a la derecha
                lx, ly = mx + tw / 2 + 6, my + 4
            o.append(f'<rect x="{lx - tw/2}" y="{ly-13}" width="{tw}" height="18" rx="3" fill="#ffffff" fill-opacity="0.92"/>')
            o.append(f'<text x="{lx}" y="{ly}" font-size="12" font-weight="bold" fill="{col}" text-anchor="middle">{escape(label)}</text>')
    for flow, lx, ly, txt in legend_lines:
        col, dash = FLOW[flow]
        da = f' stroke-dasharray="{dash}"' if dash else ""
        o.append(f'<line x1="{lx}" y1="{ly-4}" x2="{lx+60}" y2="{ly-4}" stroke="{col}" stroke-width="2.5"{da} marker-end="url(#m-{flow})"/>')
        o.append(f'<text x="{lx+70}" y="{ly}" font-size="12" fill="#2d3748">{escape(txt)}</text>')
    o.append('</svg>')
    return "\n".join(o)


# ================================================================ SALIDA DRAW.IO
def drawio():
    geo = {n[0]: n[1:5] for n in nodes}
    cells = ['<mxCell id="0"/>', '<mxCell id="1" parent="0"/>']
    for (i, x, y, w, h, label, kind, opt) in nodes:
        t, lines = split(label)
        if kind == "title":
            val = f"<b style='font-size:22px'>{html.escape(t)}</b><br>{html.escape(lines[0])}"
            style = "text;html=1;align=left;verticalAlign=top;fontSize=14;whiteSpace=wrap;"
        else:
            fill, stroke = C[kind]
            if kind in GROUPS:
                val = f"<b>{html.escape(t)}</b>"
                style = (f"rounded=1;arcSize=2;whiteSpace=wrap;html=1;fillColor={fill};strokeColor={stroke};"
                         f"strokeWidth=2;verticalAlign=top;align=left;spacingLeft=10;fontSize=14;fontColor={stroke};"
                         + ("dashed=1;" if kind == "group" else ""))
            else:
                body = "<br>".join(html.escape(l) for l in lines)
                val = f"<b>{html.escape(t)}</b>" + (f"<br><font style='font-size:11px'>{body}</font>" if body else "")
                align = "left;spacingLeft=10" if opt.get("align") == "left" else "center"
                valign = "top" if opt.get("valign") == "top" else "middle"
                style = (f"rounded=1;whiteSpace=wrap;html=1;fillColor={fill};strokeColor={stroke};fontSize=13;"
                         f"align={align};verticalAlign={valign};" + ("dashed=1;" if kind == "ext" else ""))
        cells.append(f'<mxCell id="{i}" value="{html.escape(val, quote=True)}" style="{style}" vertex="1" parent="1">'
                     f'<mxGeometry x="{x}" y="{y}" width="{w}" height="{h}" as="geometry"/></mxCell>')
    for (i, s, d, pts, label, flow) in edges:
        col, dash = FLOW[flow]
        sx, sy, sw, sh = geo[s]
        dx, dy, dw, dh = geo[d]
        ex, ey = (pts[0][0] - sx) / sw, (pts[0][1] - sy) / sh
        nx, ny = (pts[-1][0] - dx) / dw, (pts[-1][1] - dy) / dh
        style = (f"endArrow=block;endFill=1;html=1;rounded=0;strokeColor={col};strokeWidth=2;fontColor={col};"
                 f"fontStyle=1;fontSize=11;labelBackgroundColor=#ffffff;edgeStyle=none;"
                 f"exitX={ex:.3f};exitY={ey:.3f};exitDx=0;exitDy=0;entryX={nx:.3f};entryY={ny:.3f};entryDx=0;entryDy=0;"
                 + ("dashed=1;" if dash else ""))
        way = "".join(f'<mxPoint x="{a}" y="{b}"/>' for a, b in pts[1:-1])
        cells.append(f'<mxCell id="{i}" value="{html.escape(label, quote=True)}" style="{style}" edge="1" parent="1" '
                     f'source="{s}" target="{d}"><mxGeometry relative="1" as="geometry">'
                     f'<Array as="points">{way}</Array></mxGeometry></mxCell>')
    for k, (flow, lx, ly, txt) in enumerate(legend_lines):
        col, dash = FLOW[flow]
        st = (f"endArrow=block;endFill=1;html=1;strokeColor={col};strokeWidth=2;" + ("dashed=1;" if dash else ""))
        cells.append(f'<mxCell id="ley{k}" value="" style="{st}" edge="1" parent="1"><mxGeometry relative="1" as="geometry">'
                     f'<mxPoint x="{lx}" y="{ly-4}" as="sourcePoint"/><mxPoint x="{lx+60}" y="{ly-4}" as="targetPoint"/></mxGeometry></mxCell>')
        cells.append(f'<mxCell id="leyt{k}" value="{html.escape(txt)}" style="text;html=1;align=left;verticalAlign=middle;fontSize=12;" vertex="1" parent="1">'
                     f'<mxGeometry x="{lx+66}" y="{ly-13}" width="230" height="18" as="geometry"/></mxCell>')
    return ('<mxfile host="app.diagrams.net"><diagram name="Arquitectura EFT" id="expressnow-eft">'
            f'<mxGraphModel dx="{W}" dy="{H}" grid="1" gridSize="10" guides="1" page="1" pageScale="1" '
            f'pageWidth="{W}" pageHeight="{H}" background="#ffffff"><root>' + "".join(cells) +
            '</root></mxGraphModel></diagram></mxfile>')


if __name__ == "__main__":
    out = sys.argv[1]
    open(out + ".svg", "w", encoding="utf-8").write(svg())
    open(out + ".drawio", "w", encoding="utf-8").write(drawio())
    print("ok")
