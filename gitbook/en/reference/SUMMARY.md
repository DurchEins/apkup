# Table of contents

* [Overview](README.md)

## Troubleshooting & FAQ

* [Troubleshooting Source Errors](troubleshooting/source-errors.md)
* [Frequently Asked Questions (FAQ)](troubleshooting/faq.md)

## Source Endpoints (OpenAPI)

* [Source Endpoints Overview](api/overview.md)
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
