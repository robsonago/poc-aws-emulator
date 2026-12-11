# AWS Emulator em container (a AWS não publica imagem pronta).
# Versão fixada para builds reproduzíveis; troque via --build-arg EMULATOR_VERSION=...
FROM public.ecr.aws/amazonlinux/amazonlinux:2023-minimal

ARG EMULATOR_VERSION=1.0.322

RUN rpm -i "https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/aws-emulator-${EMULATOR_VERSION}-1-$(uname -m).rpm" \
    && mkdir -p /home/emulator/.aws/emulator \
    && chmod -R 777 /home/emulator

ENV HOME=/home/emulator
EXPOSE 9297

ENTRYPOINT ["aws-emulator"]
CMD ["-b", "0.0.0.0", "-p", "9297", "--telemetry", "off"]
