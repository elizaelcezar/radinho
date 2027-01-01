FROM node:22-alpine

ENV NODE_ENV=production \
    PORT=8080 \
    HOST=0.0.0.0 \
    RADINHO_STATE_FILE=/app/data/state.json

WORKDIR /app

# Apenas a dependência de produção (ws); o lock garante a versão exata.
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --no-audit --no-fund && npm cache clean --force

COPY src ./src
RUN mkdir -p /app/data && chown -R node:node /app/data
VOLUME /app/data

# Usuário não-root já existente na imagem oficial.
USER node

EXPOSE 8080

# Healthcheck sem dependências externas: node fetch em /health.
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD node -e "fetch('http://127.0.0.1:' + (process.env.PORT || 8080) + '/health').then(r => r.ok ? r.json() : Promise.reject(new Error('http'))).then(j => process.exit(j && j.ok ? 0 : 1)).catch(() => process.exit(1))"

CMD ["node", "src/index.js"]
