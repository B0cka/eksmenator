VERSION_backend = 0.31
VERSION_mail    = 0.10
VERSION_parser  = 0.3
VERSION_solver  = 0.2

REGISTRY = b0cka

build:
	docker compose build app mail

tag:
	docker tag $(REGISTRY)/ege-backend-security:$(VERSION_backend) $(REGISTRY)/ege-backend-security:latest
	docker tag $(REGISTRY)/ege-mail-service:$(VERSION_mail)       $(REGISTRY)/ege-mail-service:latest
#	docker tag $(REGISTRY)/ege-parser-service:$(VERSION_parser)   $(REGISTRY)/ege-parser-service:latest
#	docker tag $(REGISTRY)/ege-solver:$(VERSION_solver)           $(REGISTRY)/ege-solver:latest

push:
	docker push $(REGISTRY)/ege-backend-security:$(VERSION_backend)
	docker push $(REGISTRY)/ege-backend-security:latest
	docker push $(REGISTRY)/ege-mail-service:$(VERSION_mail)
	docker push $(REGISTRY)/ege-mail-service:latest
#	docker push $(REGISTRY)/ege-parser-service:$(VERSION_parser)
#	docker push $(REGISTRY)/ege-parser-service:latest
#	docker push $(REGISTRY)/ege-solver:$(VERSION_solver)
#	docker push $(REGISTRY)/ege-solver:latest

release: build tag push
	@echo "✅ Всё запушено: backend=$(VERSION_backend) mail=$(VERSION_mail) parser=$(VERSION_parser) solver=$(VERSION_solver)"

push-backend:
	docker compose build app
	docker tag $(REGISTRY)/ege-backend-security:$(VERSION_backend) $(REGISTRY)/ege-backend-security:latest
	docker push $(REGISTRY)/ege-backend-security:$(VERSION_backend)
	docker push $(REGISTRY)/ege-backend-security:latest

push-parser:
	docker compose build parser
	docker tag $(REGISTRY)/ege-parser-service:$(VERSION_parser) $(REGISTRY)/ege-parser-service:latest
	docker push $(REGISTRY)/ege-parser-service:$(VERSION_parser)
	docker push $(REGISTRY)/ege-parser-service:latest

push-solver:
	docker compose build solver
	docker tag $(REGISTRY)/ege-solver:$(VERSION_solver) $(REGISTRY)/ege-solver:latest
	docker push $(REGISTRY)/ege-solver:$(VERSION_solver)
	docker push $(REGISTRY)/ege-solver:latest

push-mail:
	docker compose build mail
	docker tag $(REGISTRY)/ege-mail-service:$(VERSION_mail) $(REGISTRY)/ege-mail-service:latest
	docker push $(REGISTRY)/ege-mail-service:$(VERSION_mail)
	docker push $(REGISTRY)/ege-mail-service:latest