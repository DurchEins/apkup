# Inhaltsverzeichnis

* [Überblick](README.md)

## Fehlerbehebung & FAQ

* [Fehlerbehebung bei Quellenfehlern](troubleshooting/source-errors.md)
* [Häufige Fragen (FAQ)](troubleshooting/faq.md)

## Quellen-Endpunkte (OpenAPI)

* [Quellen-Endpunkte (Überblick)](api/overview.md)
* ```yaml
  type: builtin:openapi
  props:
    models: false
    downloadLink: true
  dependencies:
    spec:
      ref:
        kind: openapi
        spec: apkup-source-endpoints
  ```
