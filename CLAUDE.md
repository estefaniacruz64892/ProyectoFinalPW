Proyecto: Plataforma Web de Consultas Jurídicas Asistidas por IA (Tiza.ia)

Tipo de proyecto: Evolución de sistema existente (Legacy / Brownfield) con reingeniería de interfaz y expansión modular.

1. Introducción

1.1 Propósito
Definir los requerimientos funcionales, no funcionales, de interfaz y las restricciones arquitectónicas para escalar la aplicación web Tiza.ia. El objetivo es transformar un prototipo funcional de consulta única en una plataforma multiusuario con gestión de identidades, historial persistente, pasarela de suscripciones y cifrado de datos sensibles.1.2 Alcance del Sistema
El sistema parte de una base de código existente desplegada en producción (actualmente operando sobre Python y servicios alojados en Railway) que consume modelos de lenguaje (LLMs) mediante API REST. 

El proyecto abarca cinco ejes principales:

Módulo Base de Consultas IA: Interfaz web conectada a una API REST de modelos generativos (ej. Google AI Studio / Gemini).

Módulo de Gestión de Usuarios y Control de Acceso (IAM): Registro, autenticación, autorización y control de permisos/roles.

Reingeniería de Interfaz y Maquetación (Frontend): Rediseño visual alineado a una guía de estilo corporativa ("pizarrón escolar") manteniendo la distribución funcional actual.

Módulo de Suscripciones y Pasarela de Pagos: Comercialización bajo modelo SaaS con planes escalonados e integración con pasarelas de terceros.

Módulo de Confidencialidad y Cifrado: Protección criptográfica de consultas, documentos adjuntos y datos personales/de menores de edad.1.3 Actores y Perfiles de Usuario
Usuario Final / Suscriptor (ej. Rectores, Directivos Docentes): Interactúa con el sistema para formular consultas jurídicas, adjuntar soportes, gestionar su suscripción y revisar su historial.
Administrador del Sistema: Gestiona instancias, planes de suscripción, matrices de permisos y monitoreo de seguridad.
Sistemas Externos (Actores Secundarios): Proveedores de modelos LLM (Google AI Studio, OpenAI, Ollama), proveedores de identidad (Auth0) y pasarelas de pago (PSE, Stripe, tarjetas).
2. Descripción General2.1 Perspectiva del Producto y Estrategia de Evolución
El desarrollo no parte desde cero (Greenfield), sino de un producto mínimo viable ya operativo (Brownfield). Se requiere interoperabilidad mediante servicios RESTful que permitan desacoplar el frontend del backend y facilitar el escalamiento sin incurrir en deuda técnica ni código espagueti.2.2 Priorización de Entregables (MoSCoW)
De acuerdo con las directrices del proyecto, los requerimientos se priorizan en cuatro niveles:
Must Have (Prioridad 1 - Core Académico y Técnico): Conexión básica a API REST de IA y Módulo de Gestión de Usuarios (Login, Autenticación y Autorización).
Should Have (Prioridad 2): Reingeniería de interfaz gráfica (Frontend/CSS) bajo la nueva guía de estilo.
Could Have / Investigación (Prioridad 3): Integración de pasarela de pagos y módulo de cifrado extremo a extremo para almacenamiento de consultas.
3. Requerimientos Funcionales (RF)Módulo 1: Núcleo de Consultas Jurídicas por IA
RF-01 (Interfaz de Prompt): El sistema debe proveer una vista principal con un campo de entrada de texto (prompt) y un disparador de envío para formular consultas jurídicas.
RF-02 (Consumo de API Generativa): El sistema debe enviar la consulta mediante peticiones HTTP (POST) hacia una API REST de inteligencia artificial (ej. Gemini API) y renderizar la respuesta en pantalla.
RF-03 (Gestión de Contexto Individual): Cada consulta debe mantener su propia ventana de contexto referenciada a su historial individual, evitando la pérdida de contexto entre interacciones de un mismo caso.
RF-04 (Gestión de Historial): El usuario autenticado debe poder almacenar, listar y visualizar el historial de sus consultas previas.
RF-05 (Generación de Documentos - Plan Avanzado): Para usuarios con suscripción superior (RAG), el sistema debe permitir generar documentos jurídicos estructurados (ej. resoluciones rectorales) a partir de casos y bases documentales anonimizadas.
Módulo 2: Gestión de Usuarios, Autenticación y Autorización
RF-06 (Registro de Suscriptores): El sistema debe ofrecer un formulario de registro que capture datos básicos del cliente (nombre del usuario, institución educativa, credenciales y vinculación de datos de pago).
RF-07 (Autenticación de Usuarios): El sistema debe validar la identidad del usuario mediante credenciales (ID de usuario/correo y contraseña) antes de permitir el acceso a la plataforma.
RF-08 (Control de Acceso y Privilegios - RBAC): El sistema debe implementar una matriz de permisos y roles que delimite qué recursos, consultas y funcionalidades (ej. acceso a agentes básicos vs. motor RAG) puede ejecutar cada usuario.
RF-09 (Gestión de Sesiones y Tokens): El sistema debe garantizar la integridad de la sesión activa y el intercambio seguro de datos entre endpoints mediante tokens de autorización.
Módulo 3: Reingeniería de Interfaz (UI/UX)
RF-10 (Adaptación a Guía de Estilo): El sistema debe implementar una identidad visual inspirada en un "pizarrón", utilizando fondos en tonalidades verdes definidas, botones verdes con tipografía blanca e integración del logotipo oficial de Tiza.ia.
RF-11 (Preservación de Arquitectura de Información): El rediseño debe conservar la distribución espacial del sistema actual (pantalla central de consulta, botón de envío y panel de historial de consultas), asegurando consistencia visual en todo el módulo de usuarios.
Módulo 4: Suscripciones y Facturación (Alcance Investigativo)
RF-12 (Gestión de Planes de Suscripción): El sistema debe soportar al menos dos niveles de servicio:
Plan Básico ($20.000 COP/mes): Acceso a consultas basadas en agentes de IA estándar.
Plan Avanzado / RAG ($100.000 COP/mes): Acceso a base de conocimiento jurídico anonimizada y generación automatizada de resoluciones/documentos.
RF-13 (Integración con Pasarela de Pagos): El sistema debe delegar el procesamiento de transacciones financieras a una pasarela de terceros certificada (ej. PSE, Stripe), recibiendo la confirmación del banco vía API para activar automáticamente las credenciales del usuario.Módulo 5: Confidencialidad y Protección de Datos (Alcance Investigativo)
RF-14 (Cifrado en Almacenamiento): Toda consulta jurídica, documento soporte o imagen (especialmente material que involucre menores de edad) debe cifrarse antes de persistirse en la base de datos.
RF-15 (Descifrado bajo Demanda): Al consultar el historial, el sistema debe descifrar la información en tiempo real exclusivamente para el usuario propietario autenticado, manteniendo los registros ilegibles en reposo.
4. Requerimientos No Funcionales (RNF)4.1 Seguridad y Privacidad
RNF-01 (Protección de Credenciales): Queda estrictamente prohibido almacenar contraseñas en texto plano. Deben aplicarse algoritmos de hashing robusto o delegar la gestión a un proveedor de identidad.
RNF-02 (Estándares de Autenticación): El módulo de identidad debe implementarse siguiendo uno de tres niveles progresivos de madurez:
Nivel Básico: Hash de credenciales en base de datos propia.
Nivel Intermedio: Estándar JWT (JSON Web Tokens) con firma digital en cabecera y payload.
Nivel Avanzado (Recomendado): Plataforma Auth0 bajo el protocolo OAuth 2.0.
RNF-03 (Cumplimiento Financiero - PCI): El sistema no debe almacenar números de tarjetas de crédito ni datos bancarios sensibles; toda la operación financiera debe ocurrir en los canales cifrados del proveedor de pagos externo.
RNF-04 (Confidencialidad de Datos Sensibles): El sistema debe garantizar el aislamiento estricto de datos entre usuarios (ningún usuario puede acceder a consultas o archivos de otra institución) cumpliendo normativas de protección de datos personales y de menores.
4.2 Arquitectura e Interoperabilidad
RNF-05 (Arquitectura Orientada a Servicios): La comunicación entre el cliente web, el servidor de aplicaciones y los motores de IA debe realizarse mediante API REST interoperables (intercambio en formato JSON).
RNF-06 (Mantenibilidad y Desacoplamiento): El código debe estructurarse bajo patrones definidos (ej. MVC) evitando el acoplamiento fuerte ("código espagueti") y evitando el sobredimensionamiento innecesario de microservicios para el alcance actual.
4.3 Restricciones Tecnológicas y de Costos
RNF-07 (Costo Cero en Herramientas): Todas las librerías, frameworks, entornos de desarrollo y bases de datos seleccionados para el desarrollo deben contar con licenciamiento gratuito o capas free-tier funcionales (sin costos de licenciamiento previos al despliegue comercial).
RNF-08 (Compatibilidad de Versiones): Se debe garantizar la compatibilidad entre el entorno de ejecución (JDK), el framework y el IDE (ej. al usar Spring Boot 4.x verificar el soporte de Java 17/26 en IntelliJ IDEA y el gestor de paquetes Maven).
5. Stacks Tecnológicos Autorizados (Opciones de Implementación)
El equipo de desarrollo debe seleccionar una de las siguientes arquitecturas de referencia para ejecutar la solución:

Stack 1: Java (Recomendado)
Java (JDK 17 - 26)

Spring Boot (Maven)
HTML5, CSS3, JS / Thymeleaf / Bootstrap
PostgreSQL / MySQL / H2
Ecosistema robusto; facilita Spring Security, OAuth2, Spring Data y Spring AI (Ollama/OpenAI).

Stack 2: MERN
JavaScript (Node.js)
Express.js
React.js + CSS
MongoDB (NoSQL)
Ligero e interoperable; almacenamiento documental en JSON.

Stack 3: Python
Python 3.x
Flask o Django
HTML5, CSS3, JS
PostgreSQL / SQLite
Alta afinidad con el código existente de Tiza.ia y librerías de agentes/RAG.

Stack 4: .NET
C#
ASP.NET Core (MVC)
Razor / HTML5 / CSS3
SQL Server (Express)
Alternativa empresarial con soporte nativo para Entity Framework.6. Matriz de Trazabilidad y Validación Práctica
Para validar los requerimientos antes de la codificación completa, se establece como 

hito inicial (MVP de integración) el uso de Postman para verificar las peticiones POST contra el endpoint de la API de Google AI Studio, seguido del desarrollo de una vista HTML/JS mínima que consuma dicho servicio mediante fetch antes de acoplar la capa de seguridad y persistencia.

## Flujo de trabajo
1. Planifica tú (sesión principal) antes de tocar código.
2. Para explorar el repo, delega a `explorer`.
3. Para implementar el plan, delega a `implementer`.
4. Para correr tests/lint, delega a `runner`.