
FROM node:18-alpine AS builder

ARG HTTP_PROXY
ARG HTTPS_PROXY

WORKDIR /app

COPY package*.json ./

RUN if [ -n "$HTTP_PROXY" ]; then \
      npm config set proxy $HTTP_PROXY && \
      npm config set https-proxy $HTTPS_PROXY; \
    fi && \
    npm install && \
    npm config delete proxy && \
    npm config delete https-proxy

COPY . .
RUN npm run build

FROM nginx:alpine

COPY --from=builder /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/nginx.conf

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
